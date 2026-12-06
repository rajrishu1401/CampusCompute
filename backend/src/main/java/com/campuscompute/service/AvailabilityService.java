package com.campuscompute.service;

import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.User;
import com.campuscompute.repository.ContainerRepository;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.websocket.WebSocketSessionManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Computes cluster resource & time-window availability timelines across nodes,
 * combining lab schedules (one-time & recurring reservations) with running container expirations.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class AvailabilityService {

    private static final long TIMELINE_HOURS = 48L;
    private static final long SEVEN_DAYS_MS = 7L * 24 * 60 * 60 * 1000;
    private static final List<Container.ContainerStatus> ACTIVE_CONTAINER_STATUSES = List.of(
        Container.ContainerStatus.RUNNING,
        Container.ContainerStatus.CREATING,
        Container.ContainerStatus.RESTARTING
    );

    private final DeviceRepository deviceRepository;
    private final ContainerRepository containerRepository;
    private final ReservationService reservationService;
    private final QuotaService quotaService;
    private final UserService userService;
    private final WebSocketSessionManager sessionManager;

    public Map<String, Object> getClusterAvailabilityForUser(Long userId) {
        return getClusterAvailabilityForUser(userId, Instant.now());
    }

    public Map<String, Object> getClusterAvailabilityForUser(Long userId, Instant now) {
        User user = userService.getUserById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        Long orgId = user.getOrganization() != null ? user.getOrganization().getId() : null;

        Map<String, Object> response = computeClusterAvailability(orgId, now);
        response.put("userQuota", buildQuotaMap(user));
        return response;
    }

    /**
     * Find exact earliest / available "From -> To" slots matching a student's resource & duration request.
     */
    public Map<String, Object> findFeasibleSlots(
            Long userId, int cpuCores, double ramGb, long diskGb, long durationMs) {
        return findFeasibleSlots(userId, cpuCores, ramGb, diskGb, durationMs, Instant.now());
    }

    public Map<String, Object> findFeasibleSlots(
            Long userId, int cpuCores, double ramGb, long diskGb, long durationMs, Instant now) {
        User user = userService.getUserById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        Long orgId = user.getOrganization() != null ? user.getOrganization().getId() : null;

        Map<String, Object> cluster = computeClusterAvailability(orgId, now);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) cluster.get("nodes");
        QuotaService.QuotaInfo quota = quotaService.getRemainingQuota(user);

        long reqMins = Math.max(5L, durationMs / 60_000L);
        Instant horizonEnd = now.plus(TIMELINE_HOURS, ChronoUnit.HOURS);

        List<Map<String, Object>> matchingSlots = new ArrayList<>();
        int maxNodeCpuTotal = 0;
        double maxNodeRamTotalGb = 0.0;
        long maxNodeDiskTotalGb = 0L;
        int onlineCount = 0;

        for (Map<String, Object> node : nodes) {
            String status = (String) node.get("availabilityStatus");
            if (!"OFFLINE".equals(status)) {
                onlineCount++;
                int tc = ((Number) node.get("totalCpuCores")).intValue();
                double tr = ((Number) node.get("totalRamGb")).doubleValue();
                long td = ((Number) node.get("totalDiskGb")).longValue();
                if (tc > maxNodeCpuTotal) maxNodeCpuTotal = tc;
                if (tr > maxNodeRamTotalGb) maxNodeRamTotalGb = tr;
                if (td > maxNodeDiskTotalGb) maxNodeDiskTotalGb = td;
            }
            if ("OFFLINE".equals(status) || "CLOSED".equals(status)) {
                continue;
            }

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> segments = (List<Map<String, Object>>) node.get("timelineSegments");
            if (segments == null) continue;

            // Walk contiguous FREE intervals where every sub-segment meets hardware capacity.
            // Because running containers only expire forward in time, we can find each segment where
            // the resource requirement first holds and extend through consecutive FREE segments until
            // a BOOKED segment or horizonEnd.
            for (int i = 0; i < segments.size(); i++) {
                Map<String, Object> seg = segments.get(i);
                if (!"FREE".equals(seg.get("status"))) continue;

                int segCpu = ((Number) seg.get("availableCpuCores")).intValue();
                double segRam = ((Number) seg.get("availableRamGb")).doubleValue();
                long segDisk = ((Number) seg.get("availableDiskGb")).longValue();
                if (segCpu < cpuCores || segRam + 0.05 < ramGb || segDisk < diskGb) {
                    continue;
                }

                // Extend forward across adjacent FREE segments (capacity only grows or stays equal)
                Instant winStart = Instant.parse((String) seg.get("startTime"));
                Instant winEnd = Instant.parse((String) seg.get("endTime"));
                int j = i + 1;
                while (j < segments.size()) {
                    Map<String, Object> nextSeg = segments.get(j);
                    if (!"FREE".equals(nextSeg.get("status"))) break;
                    int nextCpu = ((Number) nextSeg.get("availableCpuCores")).intValue();
                    double nextRam = ((Number) nextSeg.get("availableRamGb")).doubleValue();
                    long nextDisk = ((Number) nextSeg.get("availableDiskGb")).longValue();
                    if (nextCpu < cpuCores || nextRam + 0.05 < ramGb || nextDisk < diskGb) break;
                    winEnd = Instant.parse((String) nextSeg.get("endTime"));
                    j++;
                }

                long windowMins = Math.max(0L, Duration.between(winStart, winEnd).toMinutes());
                if (windowMins >= reqMins) {
                    boolean availableNow = !winStart.isAfter(now.plusSeconds(30));
                    boolean fullHorizon = !Boolean.TRUE.equals(node.get("inLab")) && !winEnd.isBefore(horizonEnd.minusSeconds(60));
                    Map<String, Object> match = new LinkedHashMap<>();
                    match.put("deviceId", node.get("id"));
                    match.put("hostname", node.get("hostname"));
                    match.put("labName", node.get("labName"));
                    match.put("inLab", node.get("inLab"));
                    match.put("startTime", winStart.toString());
                    match.put("endTime", winEnd.toString());
                    match.put("windowMinutes", windowMins);
                    match.put("unlimited", fullHorizon);
                    match.put("availableNow", availableNow);
                    match.put("minutesUntilStart", availableNow ? 0L : Math.max(1L, Duration.between(now, winStart).toMinutes()));
                    match.put("availableCpuCores", segCpu);
                    match.put("availableRamGb", segRam);
                    match.put("availableDiskGb", segDisk);
                    matchingSlots.add(match);
                }

                // Skip past merged window so we don't emit overlapping sub-windows for the same gap
                i = j - 1;
            }
        }

        matchingSlots.sort(Comparator
            .comparing((Map<String, Object> m) -> !Boolean.TRUE.equals(m.get("availableNow")))
            .thenComparingLong(m -> ((Number) m.get("minutesUntilStart")).longValue())
            .thenComparing(Comparator.comparingInt((Map<String, Object> m) -> ((Number) m.get("availableCpuCores")).intValue()).reversed()));

        boolean availableNow = matchingSlots.stream().anyMatch(m -> Boolean.TRUE.equals(m.get("availableNow")));
        String statusCode;
        String headline;

        if (onlineCount == 0) {
            statusCode = "NO_ONLINE_NODES";
            headline = "No compute nodes are currently online in your organization.";
        } else if (availableNow) {
            Map<String, Object> best = matchingSlots.get(0);
            statusCode = "AVAILABLE_NOW";
            headline = String.format(
                "Available right now on %s (%s) — %d cores / %.1f GB RAM free.",
                best.get("hostname"), best.get("labName"),
                best.get("availableCpuCores"), best.get("availableRamGb")
            );
        } else if (!matchingSlots.isEmpty()) {
            Map<String, Object> earliest = matchingSlots.get(0);
            statusCode = "AVAILABLE_LATER";
            headline = String.format(
                "Unavailable right now, but opens in %s on %s (%s).",
                formatDuration(((Number) earliest.get("minutesUntilStart")).longValue() * 60_000L),
                earliest.get("hostname"),
                earliest.get("labName")
            );
        } else if (cpuCores > maxNodeCpuTotal || ramGb > maxNodeRamTotalGb || diskGb > maxNodeDiskTotalGb) {
            statusCode = "HARDWARE_EXCEEDED";
            headline = String.format(
                "Requested %d CPU / %.1f GB RAM / %d GB Disk exceeds the physical limit of all online nodes (max node capacity: %d CPU / %.1f GB RAM / %d GB Disk).",
                cpuCores, ramGb, diskGb, maxNodeCpuTotal, maxNodeRamTotalGb, maxNodeDiskTotalGb
            );
        } else {
            statusCode = "NO_WINDOW_IN_48H";
            headline = String.format(
                "No open %s window found within the next %d hours due to lab schedules or active containers.",
                formatDuration(durationMs), TIMELINE_HOURS
            );
        }

        String quotaWarning = null;
        if (quota.remainingContainers() <= 0) {
            quotaWarning = "You have reached your max running container quota (" + user.getMaxContainers() + "). Stop or delete one first.";
        } else if (cpuCores > quota.remainingCpuCores() || ramGb > quota.remainingRamGb()) {
            quotaWarning = String.format(
                "Exceeds your remaining student quota (%d CPU / %d GB RAM remaining).",
                quota.remainingCpuCores(), quota.remainingRamGb()
            );
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", statusCode);
        out.put("availableNow", availableNow);
        out.put("headline", headline);
        out.put("quotaWarning", quotaWarning);
        out.put("matchingSlots", matchingSlots);
        return out;
    }

    public Map<String, Object> computeClusterAvailability(Long organizationId, Instant now) {
        Instant horizonEnd = now.plus(TIMELINE_HOURS, ChronoUnit.HOURS);
        long fortyEightHoursMs = TIMELINE_HOURS * 60 * 60 * 1000;

        List<Device> orgDevices = organizationId != null
            ? deviceRepository.findByOrganizationIdWithLabDetails(organizationId)
            : deviceRepository.findOnlineDevicesWithLabDetails();

        Map<Long, List<ReservationService.UpcomingLabSlot>> slotsByLab = new HashMap<>();
        List<Map<String, Object>> nodeList = new ArrayList<>();
        List<ReservationService.UpcomingLabSlot> upcomingSchedules = new ArrayList<>();

        int totalNodes = orgDevices.size();
        int onlineNodes = 0;
        int freeUnlimitedNodes = 0;
        int freeLimitedNodes = 0;
        int bookedNowNodes = 0;
        int closedLabNodes = 0;
        int offlineNodes = 0;
        int maxSingleCpuFree = 0;
        double maxSingleRamFreeGb = 0.0;

        Map<String, Object> earliestFutureAvailable = null;

        for (Device d : orgDevices) {
            boolean isOnline = d.getStatus() == Device.DeviceStatus.ONLINE
                && Boolean.TRUE.equals(d.getEnabled())
                && sessionManager.getSession(d.getId()).isPresent();

            if (isOnline) {
                onlineNodes++;
            }

            int totalCpu = d.getTotalCpuCores() != null ? d.getTotalCpuCores() : 0;
            int usedCpu = d.getUsedCpuCores() != null ? d.getUsedCpuCores() : 0;
            int availCpu = Math.max(0, totalCpu - usedCpu);

            long totalRamB = d.getTotalRamBytes() != null ? d.getTotalRamBytes() : 0L;
            long usedRamB = d.getUsedRamBytes() != null ? d.getUsedRamBytes() : 0L;
            long availRamB = Math.max(0L, totalRamB - usedRamB);

            long totalDiskB = d.getTotalDiskBytes() != null ? d.getTotalDiskBytes() : 0L;
            long usedDiskB = d.getUsedDiskBytes() != null ? d.getUsedDiskBytes() : 0L;
            long availDiskB = Math.max(0L, totalDiskB - usedDiskB);

            Lab lab = d.getLab();
            boolean inLab = lab != null;
            String labName = inLab ? lab.getName() : "Unassigned Pool";
            String facultyName = (inLab && lab.getFaculty() != null)
                ? (lab.getFaculty().getFullName() != null ? lab.getFaculty().getFullName() : lab.getFaculty().getUsername())
                : null;

            String availabilityStatus;
            String statusMessage;
            Long freeMinutes = null;
            String nextBookingTitle = null;
            String nextBookingStart = null;
            String nextBookingEnd = null;
            List<ReservationService.UpcomingLabSlot> labSlots = List.of();

            if (!isOnline) {
                availabilityStatus = "OFFLINE";
                statusMessage = "Node offline";
                freeMinutes = 0L;
                offlineNodes++;
            } else if (inLab && (!Boolean.TRUE.equals(lab.getIsActive()) || lab.getFaculty() == null)) {
                availabilityStatus = "CLOSED";
                statusMessage = !Boolean.TRUE.equals(lab.getIsActive())
                    ? "Lab inactive"
                    : "Closed (No lab faculty assigned)";
                freeMinutes = 0L;
                closedLabNodes++;
            } else if (inLab) {
                labSlots = slotsByLab.computeIfAbsent(
                    lab.getId(),
                    id -> reservationService.getUpcomingSlotsForLab(id, now, SEVEN_DAYS_MS)
                );
                if (!labSlots.isEmpty()) {
                    ReservationService.UpcomingLabSlot first = labSlots.get(0);
                    nextBookingTitle = first.description();
                    nextBookingStart = first.startTime().toString();
                    nextBookingEnd = first.endTime().toString();
                    if (first.activeNow()) {
                        availabilityStatus = "BOOKED_NOW";
                        long minsUntilFree = Math.max(1L, Duration.between(now, first.endTime()).toMinutes());
                        statusMessage = "Booked now (" + first.description() + ") — opens in " + formatDuration(minsUntilFree * 60_000L);
                        freeMinutes = 0L;
                        bookedNowNodes++;
                    } else {
                        availabilityStatus = "FREE_LIMITED";
                        freeMinutes = Math.max(0L, Duration.between(now, first.startTime()).toMinutes());
                        statusMessage = "Free for " + formatDuration(freeMinutes * 60_000L) + " before " + first.description();
                        freeLimitedNodes++;
                    }
                } else {
                    availabilityStatus = "FREE_UNLIMITED";
                    statusMessage = "Free (No upcoming bookings in next 7 days)";
                    freeUnlimitedNodes++;
                }
            } else {
                availabilityStatus = "FREE_UNLIMITED";
                statusMessage = "Free (Always available — Unassigned Pool)";
                freeUnlimitedNodes++;
            }

            boolean freeNow = "FREE_UNLIMITED".equals(availabilityStatus) || "FREE_LIMITED".equals(availabilityStatus);
            if (freeNow) {
                if (availCpu > maxSingleCpuFree) maxSingleCpuFree = availCpu;
                double availRamGb = availRamB / (1024.0 * 1024 * 1024);
                if (availRamGb > maxSingleRamFreeGb) maxSingleRamFreeGb = availRamGb;
            }

            List<Container> activeContainers = isOnline
                ? containerRepository.findByDeviceIdAndStatusIn(d.getId(), ACTIVE_CONTAINER_STATUSES)
                : List.of();

            List<Map<String, Object>> timelineSegments = buildNodeTimeline(
                d, availabilityStatus, statusMessage, labSlots, activeContainers, now, horizonEnd
            );
            List<Map<String, Object>> freeWindows = mergeFreeWindows(timelineSegments, now, horizonEnd);

            // Track earliest future open window across currently booked nodes
            if ("BOOKED_NOW".equals(availabilityStatus) && !freeWindows.isEmpty()) {
                Map<String, Object> nextOpen = freeWindows.get(0);
                Instant nextStart = Instant.parse((String) nextOpen.get("startTime"));
                if (earliestFutureAvailable == null || nextStart.isBefore(Instant.parse((String) earliestFutureAvailable.get("startTime")))) {
                    earliestFutureAvailable = new LinkedHashMap<>(nextOpen);
                    earliestFutureAvailable.put("hostname", d.getHostname());
                    earliestFutureAvailable.put("labName", labName);
                    earliestFutureAvailable.put("minutesUntilOpen", Math.max(1L, Duration.between(now, nextStart).toMinutes()));
                }
            }

            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", d.getId());
            node.put("hostname", d.getHostname());
            node.put("labName", labName);
            node.put("inLab", inLab);
            node.put("facultyName", facultyName);
            node.put("availabilityStatus", availabilityStatus);
            node.put("statusMessage", statusMessage);
            node.put("freeMinutes", freeMinutes);
            node.put("nextBookingTitle", nextBookingTitle);
            node.put("nextBookingStart", nextBookingStart);
            node.put("nextBookingEnd", nextBookingEnd);
            node.put("totalCpuCores", totalCpu);
            node.put("usedCpuCores", usedCpu);
            node.put("availableCpuCores", availCpu);
            node.put("totalRamGb", roundOneDecimal(totalRamB / (1024.0 * 1024 * 1024)));
            node.put("availableRamGb", roundOneDecimal(availRamB / (1024.0 * 1024 * 1024)));
            node.put("totalDiskGb", Math.round(totalDiskB / (1024.0 * 1024 * 1024)));
            node.put("availableDiskGb", Math.round(availDiskB / (1024.0 * 1024 * 1024)));
            node.put("cpuLoadPercent", d.getCpuLoadPercent() != null ? roundOneDecimal(d.getCpuLoadPercent()) : 0.0);
            node.put("timelineSegments", timelineSegments);
            node.put("freeWindows", freeWindows);
            nodeList.add(node);
        }

        Instant fortyEightHorizon = now.plusMillis(fortyEightHoursMs);
        slotsByLab.values().forEach(list -> list.stream()
            .filter(s -> s.startTime().isBefore(fortyEightHorizon))
            .forEach(upcomingSchedules::add));
        upcomingSchedules.sort(Comparator.comparing(ReservationService.UpcomingLabSlot::startTime));

        Map<String, Integer> statusOrder = Map.of(
            "FREE_UNLIMITED", 0,
            "FREE_LIMITED", 1,
            "BOOKED_NOW", 2,
            "CLOSED", 3,
            "OFFLINE", 4
        );
        nodeList.sort(Comparator.comparingInt(n -> statusOrder.getOrDefault((String) n.get("availabilityStatus"), 5)));

        List<Map<String, Object>> durationMatrix = buildDurationMatrix(nodeList);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalNodes", totalNodes);
        summary.put("onlineNodes", onlineNodes);
        summary.put("freeNowNodes", freeUnlimitedNodes + freeLimitedNodes);
        summary.put("freeUnlimitedNodes", freeUnlimitedNodes);
        summary.put("freeLimitedNodes", freeLimitedNodes);
        summary.put("bookedNowNodes", bookedNowNodes);
        summary.put("closedLabNodes", closedLabNodes);
        summary.put("offlineNodes", offlineNodes);
        summary.put("maxSingleNodeCpuFree", maxSingleCpuFree);
        summary.put("maxSingleNodeRamFreeGb", roundOneDecimal(maxSingleRamFreeGb));
        summary.put("timelineHorizonHours", TIMELINE_HOURS);
        summary.put("earliestFutureAvailable", earliestFutureAvailable);

        List<Map<String, Object>> schedulesDto = upcomingSchedules.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("labId", s.labId());
            m.put("labName", s.labName());
            m.put("description", s.description());
            m.put("startTime", s.startTime().toString());
            m.put("endTime", s.endTime().toString());
            m.put("activeNow", s.activeNow());
            m.put("recurring", s.recurring());
            return m;
        }).toList();

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("generatedAt", now.toString());
        response.put("horizonEnd", horizonEnd.toString());
        response.put("summary", summary);
        response.put("durationMatrix", durationMatrix);
        response.put("nodes", nodeList);
        response.put("upcomingSchedules", schedulesDto);
        return response;
    }

    private List<Map<String, Object>> buildNodeTimeline(
            Device device,
            String availabilityStatus,
            String statusMessage,
            List<ReservationService.UpcomingLabSlot> labSlots,
            List<Container> activeContainers,
            Instant now,
            Instant horizonEnd) {

        int totalCpu = device.getTotalCpuCores() != null ? device.getTotalCpuCores() : 0;
        long totalRamB = device.getTotalRamBytes() != null ? device.getTotalRamBytes() : 0L;
        long totalDiskB = device.getTotalDiskBytes() != null ? device.getTotalDiskBytes() : 0L;

        if ("OFFLINE".equals(availabilityStatus) || "CLOSED".equals(availabilityStatus)) {
            Map<String, Object> seg = new LinkedHashMap<>();
            seg.put("startTime", now.toString());
            seg.put("endTime", horizonEnd.toString());
            seg.put("durationMinutes", Duration.between(now, horizonEnd).toMinutes());
            seg.put("status", availabilityStatus);
            seg.put("reason", statusMessage);
            seg.put("availableCpuCores", 0);
            seg.put("availableRamGb", 0.0);
            seg.put("availableDiskGb", 0L);
            return List.of(seg);
        }

        TreeSet<Instant> points = new TreeSet<>();
        points.add(now);
        points.add(horizonEnd);

        for (ReservationService.UpcomingLabSlot slot : labSlots) {
            Instant s = slot.startTime().isBefore(now) ? now : slot.startTime();
            Instant e = slot.endTime().isAfter(horizonEnd) ? horizonEnd : slot.endTime();
            if (e.isAfter(s)) {
                points.add(s);
                points.add(e);
            }
        }

        ZoneId serverZone = ZoneId.systemDefault();
        for (Container c : activeContainers) {
            if (c.getExpiresAt() != null) {
                Instant exp = c.getExpiresAt().atZone(serverZone).toInstant();
                if (exp.isAfter(now) && exp.isBefore(horizonEnd)) {
                    points.add(exp);
                }
            }
        }

        List<Instant> sorted = new ArrayList<>(points);
        List<Map<String, Object>> segments = new ArrayList<>();

        for (int i = 0; i < sorted.size() - 1; i++) {
            Instant tStart = sorted.get(i);
            Instant tEnd = sorted.get(i + 1);
            long mins = Duration.between(tStart, tEnd).toMinutes();
            if (mins <= 0) continue;

            // Check if a reservation covers [tStart, tEnd)
            ReservationService.UpcomingLabSlot activeBooking = null;
            for (ReservationService.UpcomingLabSlot slot : labSlots) {
                if (!tStart.isBefore(slot.startTime()) && tStart.isBefore(slot.endTime())) {
                    activeBooking = slot;
                    break;
                }
            }

            Map<String, Object> seg = new LinkedHashMap<>();
            seg.put("startTime", tStart.toString());
            seg.put("endTime", tEnd.toString());
            seg.put("durationMinutes", mins);

            if (activeBooking != null) {
                seg.put("status", "BOOKED");
                seg.put("reason", activeBooking.description());
                seg.put("availableCpuCores", 0);
                seg.put("availableRamGb", 0.0);
                seg.put("availableDiskGb", 0L);
            } else {
                // Compute free capacity considering running containers whose expiresAt > tStart
                int committedCpu = 0;
                long committedRam = 0L;
                long committedDisk = 0L;
                int expiringCount = 0;

                if (activeContainers.isEmpty() && !tStart.isAfter(now)) {
                    committedCpu = device.getUsedCpuCores() != null ? device.getUsedCpuCores() : 0;
                    committedRam = device.getUsedRamBytes() != null ? device.getUsedRamBytes() : 0L;
                    committedDisk = device.getUsedDiskBytes() != null ? device.getUsedDiskBytes() : 0L;
                } else {
                    for (Container c : activeContainers) {
                        Instant exp = c.getExpiresAt() != null
                            ? c.getExpiresAt().atZone(serverZone).toInstant()
                            : horizonEnd.plusSeconds(1);
                        if (exp.isAfter(tStart)) {
                            committedCpu += c.getAllocatedCpuCores() != null ? c.getAllocatedCpuCores() : 0;
                            committedRam += c.getAllocatedRamBytes() != null ? c.getAllocatedRamBytes() : 0L;
                            committedDisk += c.getAllocatedDiskBytes() != null ? c.getAllocatedDiskBytes() : 0L;
                            expiringCount++;
                        }
                    }
                    // At "now", align safely with device accounting if higher
                    if (!tStart.isAfter(now)) {
                        committedCpu = Math.max(committedCpu, device.getUsedCpuCores() != null ? device.getUsedCpuCores() : 0);
                        committedRam = Math.max(committedRam, device.getUsedRamBytes() != null ? device.getUsedRamBytes() : 0L);
                    }
                }

                int segAvailCpu = Math.max(0, totalCpu - committedCpu);
                double segAvailRamGb = roundOneDecimal(Math.max(0L, totalRamB - committedRam) / (1024.0 * 1024 * 1024));
                long segAvailDiskGb = Math.round(Math.max(0L, totalDiskB - committedDisk) / (1024.0 * 1024 * 1024));

                seg.put("status", "FREE");
                seg.put("reason", expiringCount > 0
                    ? expiringCount + " active container(s) running during this window"
                    : "Fully idle window");
                seg.put("availableCpuCores", segAvailCpu);
                seg.put("availableRamGb", segAvailRamGb);
                seg.put("availableDiskGb", segAvailDiskGb);
            }

            segments.add(seg);
        }

        return segments;
    }

    private List<Map<String, Object>> mergeFreeWindows(
            List<Map<String, Object>> segments, Instant now, Instant horizonEnd) {
        List<Map<String, Object>> windows = new ArrayList<>();
        Map<String, Object> current = null;

        for (Map<String, Object> seg : segments) {
            if (!"FREE".equals(seg.get("status"))) {
                if (current != null) {
                    windows.add(current);
                    current = null;
                }
                continue;
            }
            if (current == null) {
                current = new LinkedHashMap<>();
                current.put("startTime", seg.get("startTime"));
                current.put("endTime", seg.get("endTime"));
                current.put("minCpuCores", seg.get("availableCpuCores"));
                current.put("maxCpuCores", seg.get("availableCpuCores"));
                current.put("minRamGb", seg.get("availableRamGb"));
                current.put("maxRamGb", seg.get("availableRamGb"));
                current.put("availableDiskGb", seg.get("availableDiskGb"));
            } else {
                current.put("endTime", seg.get("endTime"));
                current.put("minCpuCores", Math.min(
                    ((Number) current.get("minCpuCores")).intValue(),
                    ((Number) seg.get("availableCpuCores")).intValue()));
                current.put("maxCpuCores", Math.max(
                    ((Number) current.get("maxCpuCores")).intValue(),
                    ((Number) seg.get("availableCpuCores")).intValue()));
                current.put("minRamGb", Math.min(
                    ((Number) current.get("minRamGb")).doubleValue(),
                    ((Number) seg.get("availableRamGb")).doubleValue()));
                current.put("maxRamGb", Math.max(
                    ((Number) current.get("maxRamGb")).doubleValue(),
                    ((Number) seg.get("availableRamGb")).doubleValue()));
            }
        }
        if (current != null) {
            windows.add(current);
        }

        for (Map<String, Object> w : windows) {
            Instant s = Instant.parse((String) w.get("startTime"));
            Instant e = Instant.parse((String) w.get("endTime"));
            w.put("durationMinutes", Math.max(0L, Duration.between(s, e).toMinutes()));
            w.put("availableNow", !s.isAfter(now.plusSeconds(30)));
            w.put("endsAtHorizon", !e.isBefore(horizonEnd.minusSeconds(60)));
        }

        return windows;
    }

    private List<Map<String, Object>> buildDurationMatrix(List<Map<String, Object>> nodeList) {
        long[] durations = {
            30L * 60_000L,
            60L * 60_000L,
            2L * 60L * 60_000L,
            4L * 60L * 60_000L,
            8L * 60L * 60_000L,
            12L * 60L * 60_000L,
            24L * 60L * 60_000L,
        };
        String[] labels = { "30 minutes", "1 hour", "2 hours", "4 hours", "8 hours", "12 hours", "24 hours" };

        List<Map<String, Object>> matrix = new ArrayList<>();
        for (int i = 0; i < durations.length; i++) {
            long durMs = durations[i];
            long reqMins = durMs / 60_000L;
            int eligibleCount = 0;
            int maxCpu = 0;
            double maxRam = 0.0;
            long maxDisk = 0L;

            for (Map<String, Object> n : nodeList) {
                String st = (String) n.get("availabilityStatus");
                Long fm = (Long) n.get("freeMinutes");
                boolean fitsTime = "FREE_UNLIMITED".equals(st) || ("FREE_LIMITED".equals(st) && fm != null && fm >= reqMins);
                if (fitsTime) {
                    eligibleCount++;
                    int c = ((Number) n.get("availableCpuCores")).intValue();
                    double r = ((Number) n.get("availableRamGb")).doubleValue();
                    long disk = ((Number) n.get("availableDiskGb")).longValue();
                    if (c > maxCpu) maxCpu = c;
                    if (r > maxRam) maxRam = r;
                    if (disk > maxDisk) maxDisk = disk;
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", labels[i]);
            row.put("durationMs", durMs);
            row.put("eligibleNodes", eligibleCount);
            row.put("maxCpuCores", maxCpu);
            row.put("maxRamGb", maxRam);
            row.put("maxDiskGb", maxDisk);
            matrix.add(row);
        }
        return matrix;
    }

    private Map<String, Object> buildQuotaMap(User user) {
        QuotaService.QuotaInfo quota = quotaService.getRemainingQuota(user);
        Map<String, Object> quotaMap = new LinkedHashMap<>();
        quotaMap.put("maxContainers", user.getMaxContainers());
        quotaMap.put("usedContainers", quota.usedContainers());
        quotaMap.put("remainingContainers", quota.remainingContainers());
        quotaMap.put("maxCpuCores", user.getMaxCpuCores());
        quotaMap.put("usedCpuCores", quota.usedCpuCores());
        quotaMap.put("remainingCpuCores", quota.remainingCpuCores());
        quotaMap.put("maxRamGb", user.getMaxRamGb());
        quotaMap.put("usedRamGb", quota.usedRamGb());
        quotaMap.put("remainingRamGb", quota.remainingRamGb());
        return quotaMap;
    }

    private double roundOneDecimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private String formatDuration(long durationMs) {
        long totalMins = Math.max(1L, durationMs / 60_000L);
        long hrs = totalMins / 60L;
        long mins = totalMins % 60L;
        if (hrs > 0 && mins > 0) return hrs + "h " + mins + "m";
        if (hrs > 0) return hrs + "h";
        return mins + "m";
    }
}
