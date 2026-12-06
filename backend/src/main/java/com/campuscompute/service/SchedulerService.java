package com.campuscompute.service;

import com.campuscompute.dto.ContainerRequest;
import com.campuscompute.entity.Device;
import com.campuscompute.exception.NoDeviceAvailableException;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.scheduler.AdaptiveSchedulerStrategy;
import com.campuscompute.scheduler.FirstAvailableStrategy;
import com.campuscompute.scheduler.SchedulingStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Scheduler Service - Core component for device selection
 * 
 * Selects the best device to run a container based on:
 * - Available resources
 * - Current load
 * - Upcoming lab reservations (novel contribution)
 * - Device reliability
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class SchedulerService {
    
    private final DeviceRepository deviceRepository;
    private final ReservationService reservationService;
    private final AdaptiveSchedulerStrategy adaptiveStrategy;
    private final FirstAvailableStrategy firstAvailableStrategy;
    private final com.campuscompute.websocket.WebSocketSessionManager sessionManager;
    
    @Value("${scheduler.strategy:adaptive}")
    private String strategyName;
    
    /**
     * Select the best device for a container request
     */
    public Device selectBestDevice(ContainerRequest request) {
        return selectBestDevice(request, (Long) null);
    }

    /**
     * Select the best device for a container request, optionally scoped to an organization
     */
    public Device selectBestDevice(ContainerRequest request, Long organizationId) {
        long durationMs = (request.getLifetimeMs() != null && request.getLifetimeMs() > 0)
            ? request.getLifetimeMs()
            : 14_400_000L;
        log.info("Selecting device for container request (org={}, duration={}m): {} cores, {} MB RAM",
            organizationId, durationMs / 60_000L, request.getCpuCores(), request.getRamBytes() / (1024 * 1024));

        Instant nowInstant = Instant.now();
        List<Device> orgOnlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> organizationId == null || (d.getOrganization() != null && organizationId.equals(d.getOrganization().getId())))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .toList();

        if (orgOnlineDevices.isEmpty()) {
            log.error("No online devices connected (org={})", organizationId);
            throw new NoDeviceAvailableException("No compute devices are currently online in your organization.");
        }

        List<Device> eligibleDevices = new ArrayList<>();
        List<String> scheduleBlockedWithCapacity = new ArrayList<>();
        List<Device> freeButInsufficientHardware = new ArrayList<>();

        for (Device d : orgOnlineDevices) {
            String blockReason = getLabBlockReasonForWindow(d, nowInstant, durationMs);
            boolean fitsHardware = hasSufficientHardware(d, request);

            if (blockReason == null && fitsHardware) {
                eligibleDevices.add(d);
            } else if (blockReason != null && fitsHardware) {
                scheduleBlockedWithCapacity.add(d.getHostname() + " (" + blockReason + ")");
                log.info("Excluding device {} ({}): {}", d.getId(), d.getHostname(), blockReason);
            } else if (blockReason == null) {
                freeButInsufficientHardware.add(d);
                log.info("Device {} ({}) is free for {}m but lacks capacity (avail CPU={}, RAM={}GB)",
                    d.getId(), d.getHostname(), durationMs / 60_000L,
                    d.getTotalCpuCores() - d.getUsedCpuCores(),
                    String.format("%.1f", (d.getTotalRamBytes() - d.getUsedRamBytes()) / (1024.0 * 1024 * 1024)));
            } else {
                log.info("Excluding device {} ({}): {} (also insufficient capacity)", d.getId(), d.getHostname(), blockReason);
            }
        }

        if (eligibleDevices.isEmpty()) {
            throw new NoDeviceAvailableException(buildUnavailabilityMessage(
                request, durationMs, orgOnlineDevices.size(), scheduleBlockedWithCapacity, freeButInsufficientHardware
            ));
        }

        log.info("Found {} eligible online devices for {}m window", eligibleDevices.size(), durationMs / 60_000L);

        SchedulingStrategy strategy = getStrategy();
        log.info("Using scheduling strategy: {}", strategy.getStrategyName());

        Device selectedDevice = strategy.selectDevice(eligibleDevices, request);
        if (selectedDevice == null) {
            throw new NoDeviceAvailableException(buildUnavailabilityMessage(
                request, durationMs, orgOnlineDevices.size(), scheduleBlockedWithCapacity, freeButInsufficientHardware
            ));
        }

        log.info("Selected device: {} ({})", selectedDevice.getId(), selectedDevice.getHostname());
        return selectedDevice;
    }

    private boolean hasSufficientHardware(Device device, ContainerRequest request) {
        long availCpu = (device.getTotalCpuCores() != null ? device.getTotalCpuCores() : 0)
            - (device.getUsedCpuCores() != null ? device.getUsedCpuCores() : 0);
        long availRam = (device.getTotalRamBytes() != null ? device.getTotalRamBytes() : 0L)
            - (device.getUsedRamBytes() != null ? device.getUsedRamBytes() : 0L);
        long availDisk = (device.getTotalDiskBytes() != null ? device.getTotalDiskBytes() : 0L)
            - (device.getUsedDiskBytes() != null ? device.getUsedDiskBytes() : 0L);
        long reqDisk = request.getDiskBytes() != null ? request.getDiskBytes() : 0L;

        return availCpu >= request.getCpuCores()
            && availRam >= request.getRamBytes()
            && availDisk >= reqDisk;
    }

    private String buildUnavailabilityMessage(
            ContainerRequest request,
            long durationMs,
            int totalOnline,
            List<String> scheduleBlockedWithCapacity,
            List<Device> freeButInsufficientHardware) {

        String reqSummary = String.format("%d CPU core(s), %.1f GB RAM, %.0f GB disk for %s",
            request.getCpuCores(),
            request.getRamBytes() / (1024.0 * 1024 * 1024),
            (request.getDiskBytes() != null ? request.getDiskBytes() : 0L) / (1024.0 * 1024 * 1024),
            formatDuration(durationMs));

        if (!scheduleBlockedWithCapacity.isEmpty() && freeButInsufficientHardware.isEmpty()) {
            return String.format(
                "Requested %s could not be allocated: devices had enough CPU/RAM, but were unavailable due to lab status/schedule [%s].",
                reqSummary, String.join("; ", scheduleBlockedWithCapacity));
        }

        if (scheduleBlockedWithCapacity.isEmpty() && !freeButInsufficientHardware.isEmpty()) {
            Device bestFree = freeButInsufficientHardware.stream()
                .max((a, b) -> Long.compare(
                    (a.getTotalRamBytes() - a.getUsedRamBytes()),
                    (b.getTotalRamBytes() - b.getUsedRamBytes())))
                .orElse(freeButInsufficientHardware.get(0));
            int bestCpu = Math.max(0, bestFree.getTotalCpuCores() - bestFree.getUsedCpuCores());
            double bestRamGb = Math.max(0L, bestFree.getTotalRamBytes() - bestFree.getUsedRamBytes()) / (1024.0 * 1024 * 1024);
            double bestDiskGb = Math.max(0L, bestFree.getTotalDiskBytes() - bestFree.getUsedDiskBytes()) / (1024.0 * 1024 * 1024);
            return String.format(
                "Requested resources (%s) exceed currently available capacity on all %d free online node(s). Highest available is on %s (%d CPU cores, %.1f GB RAM, %.0f GB disk free).",
                reqSummary, freeButInsufficientHardware.size(), bestFree.getHostname(), bestCpu, bestRamGb, bestDiskGb);
        }

        if (!scheduleBlockedWithCapacity.isEmpty()) {
            Device bestFree = freeButInsufficientHardware.get(0);
            int bestCpu = Math.max(0, bestFree.getTotalCpuCores() - bestFree.getUsedCpuCores());
            double bestRamGb = Math.max(0L, bestFree.getTotalRamBytes() - bestFree.getUsedRamBytes()) / (1024.0 * 1024 * 1024);
            return String.format(
                "No device available for %s. Nodes with enough resources are blocked by lab schedules [%s], while free nodes lack requested capacity (best free: %s with %d cores, %.1f GB RAM free).",
                reqSummary, String.join("; ", scheduleBlockedWithCapacity), bestFree.getHostname(), bestCpu, bestRamGb);
        }

        return String.format(
            "All %d online device(s) lack the requested resources (%s) or belong to closed/booked labs.",
            totalOnline, reqSummary);
    }

    private String formatDuration(long durationMs) {
        long totalMins = Math.max(1L, durationMs / 60_000L);
        long hrs = totalMins / 60L;
        long mins = totalMins % 60L;
        if (hrs > 0 && mins > 0) return hrs + "h " + mins + "m";
        if (hrs > 0) return hrs + "h";
        return mins + "m";
    }

    /**
     * Select device with explicit strategy
     */
    public Device selectBestDevice(ContainerRequest request, String strategyName) {
        SchedulingStrategy strategy = getStrategyByName(strategyName);

        LocalDateTime now = LocalDateTime.now();
        List<Device> onlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .filter(d -> !isDeviceBlockedByLabSchedule(d, now))
            .toList();

        if (onlineDevices.isEmpty()) {
            throw new NoDeviceAvailableException("No online devices available");
        }

        Device selectedDevice = strategy.selectDevice(onlineDevices, request);

        if (selectedDevice == null) {
            throw new NoDeviceAvailableException("No suitable device found");
        }

        return selectedDevice;
    }

    /**
     * Calculate score for a device (for testing/debugging)
     */
    public double calculateDeviceScore(Device device, ContainerRequest request) {
        SchedulingStrategy strategy = getStrategy();
        return strategy.calculateDeviceScore(device, request);
    }

    /**
     * Calculate scores for all online devices (for debugging)
     */
    public List<DeviceScore> calculateAllDeviceScores(ContainerRequest request) {
        LocalDateTime now = LocalDateTime.now();
        List<Device> onlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .filter(d -> !isDeviceBlockedByLabSchedule(d, now))
            .toList();
        SchedulingStrategy strategy = getStrategy();

        return onlineDevices.stream()
            .map(device -> new DeviceScore(
                device.getId(),
                device.getHostname(),
                strategy.calculateDeviceScore(device, request)
            ))
            .sorted((a, b) -> Double.compare(b.score(), a.score()))  // Descending order
            .toList();
    }

    /**
     * Return human-readable reason if a device's assigned lab blocks allocation over [nowInstant, nowInstant + durationMs), or null if permitted.
     */
    public String getLabBlockReasonForWindow(Device device, Instant nowInstant, long durationMs) {
        if (device == null || device.getLab() == null) {
            return null;
        }
        com.campuscompute.entity.Lab lab = device.getLab();
        if (!Boolean.TRUE.equals(lab.getIsActive())) {
            return "Lab '" + lab.getName() + "' is inactive";
        }
        if (lab.getFaculty() == null) {
            return "Lab '" + lab.getName() + "' has no assigned faculty (closed for resource pooling)";
        }
        Optional<ReservationService.LabScheduleConflict> conflictOpt =
            reservationService.findConflictInWindow(lab.getId(), nowInstant, durationMs);
        if (conflictOpt.isPresent()) {
            ReservationService.LabScheduleConflict conflict = conflictOpt.get();
            if (conflict.activeNow()) {
                return "Lab '" + lab.getName() + "' is currently booked (" + conflict.description() + ")";
            }
            return "Lab '" + lab.getName() + "' is only free for " + conflict.freeMinutesRemaining()
                + " min (next booking '" + conflict.description() + "' starts before requested duration ends)";
        }
        return null;
    }

    /**
     * Return human-readable reason if a device's assigned lab blocks allocation right now, or null if permitted.
     */
    public String getLabBlockReason(Device device, LocalDateTime now) {
        return getLabBlockReasonForWindow(device, Instant.now(), 60_000L);
    }

    private boolean isDeviceBlockedByLabSchedule(Device device, LocalDateTime now) {
        String reason = getLabBlockReason(device, now);
        if (reason != null) {
            log.info("Excluding device {} ({}): {}", device.getId(), device.getHostname(), reason);
            return true;
        }
        return false;
    }
    
    /**
     * Compute real-time cluster resource and time-window availability for an organization's compute nodes.
     */
    public Map<String, Object> getClusterAvailability(Long organizationId) {
        Instant now = Instant.now();
        long sevenDaysMs = 7L * 24 * 60 * 60 * 1000;
        long fortyEightHoursMs = 48L * 60 * 60 * 1000;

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

            com.campuscompute.entity.Lab lab = d.getLab();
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
                List<ReservationService.UpcomingLabSlot> labSlots = slotsByLab.computeIfAbsent(
                    lab.getId(),
                    id -> reservationService.getUpcomingSlotsForLab(id, now, sevenDaysMs)
                );
                if (!labSlots.isEmpty()) {
                    ReservationService.UpcomingLabSlot first = labSlots.get(0);
                    nextBookingTitle = first.description();
                    nextBookingStart = first.startTime().toString();
                    nextBookingEnd = first.endTime().toString();
                    if (first.activeNow()) {
                        availabilityStatus = "BOOKED_NOW";
                        long minsUntilFree = Math.max(1L, Duration.between(now, first.endTime()).toMinutes());
                        statusMessage = "Booked now (" + first.description() + ") for " + formatDuration(minsUntilFree * 60_000L);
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
            nodeList.add(node);
        }

        // Collect 48h upcoming schedules per unique active lab
        Instant fortyEightHorizon = now.plusMillis(fortyEightHoursMs);
        slotsByLab.values().forEach(list -> list.stream()
            .filter(s -> s.startTime().isBefore(fortyEightHorizon))
            .forEach(upcomingSchedules::add));
        upcomingSchedules.sort(Comparator.comparing(ReservationService.UpcomingLabSlot::startTime));

        // Sort nodes with best-available first
        Map<String, Integer> statusOrder = Map.of(
            "FREE_UNLIMITED", 0,
            "FREE_LIMITED", 1,
            "BOOKED_NOW", 2,
            "CLOSED", 3,
            "OFFLINE", 4
        );
        nodeList.sort(Comparator.comparingInt(n -> statusOrder.getOrDefault((String) n.get("availabilityStatus"), 5)));

        // Compute duration matrix buckets
        long[][] buckets = {
            { 30L * 60_000L },
            { 60L * 60_000L },
            { 2L * 60L * 60_000L },
            { 4L * 60L * 60_000L },
            { 8L * 60L * 60_000L },
            { 12L * 60L * 60_000L },
            { 24L * 60L * 60_000L },
        };
        String[] bucketLabels = { "30 minutes", "1 hour", "2 hours", "4 hours", "8 hours", "12 hours", "24 hours" };

        List<Map<String, Object>> durationMatrix = new ArrayList<>();
        for (int i = 0; i < buckets.length; i++) {
            long durMs = buckets[i][0];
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
                    int c = (int) n.get("availableCpuCores");
                    double r = (double) n.get("availableRamGb");
                    long disk = ((Number) n.get("availableDiskGb")).longValue();
                    if (c > maxCpu) maxCpu = c;
                    if (r > maxRam) maxRam = r;
                    if (disk > maxDisk) maxDisk = disk;
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", bucketLabels[i]);
            row.put("durationMs", durMs);
            row.put("eligibleNodes", eligibleCount);
            row.put("maxCpuCores", maxCpu);
            row.put("maxRamGb", maxRam);
            row.put("maxDiskGb", maxDisk);
            durationMatrix.add(row);
        }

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
        response.put("summary", summary);
        response.put("durationMatrix", durationMatrix);
        response.put("nodes", nodeList);
        response.put("upcomingSchedules", schedulesDto);
        return response;
    }

    private double roundOneDecimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    /**
     * Get currently configured strategy
     */
    private SchedulingStrategy getStrategy() {
        return getStrategyByName(strategyName);
    }
    
    /**
     * Get strategy by name
     */
    private SchedulingStrategy getStrategyByName(String name) {
        return switch (name.toLowerCase()) {
            case "adaptive", "reservation-aware" -> adaptiveStrategy;
            case "first-available", "simple" -> firstAvailableStrategy;
            default -> {
                log.warn("Unknown strategy '{}', using adaptive", name);
                yield adaptiveStrategy;
            }
        };
    }
    
    /**
     * Get available scheduling strategies
     */
    public List<String> getAvailableStrategies() {
        return List.of(
            adaptiveStrategy.getStrategyName(),
            firstAvailableStrategy.getStrategyName()
        );
    }
    
    /**
     * Device score record for debugging
     */
    public record DeviceScore(Long deviceId, String hostname, double score) {}
}
