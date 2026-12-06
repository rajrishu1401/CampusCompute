package com.campuscompute.service;

import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Reservation;
import com.campuscompute.exception.InvalidReservationException;
import com.campuscompute.exception.ResourceNotFoundException;
import com.campuscompute.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Service for managing lab reservations
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReservationService {

    private final ReservationRepository reservationRepository;
    private final LabService labService;

    @Value("${app.default-timezone:Asia/Kolkata}")
    private String defaultTimeZone = "Asia/Kolkata";

    public ZoneId resolveZone(String tz) {
        String candidate = (tz != null && !tz.isBlank()) ? tz.trim() : defaultTimeZone;
        if (candidate == null || candidate.isBlank()) {
            candidate = "Asia/Kolkata";
        }
        try {
            return ZoneId.of(candidate);
        } catch (Exception e) {
            return ZoneId.of("Asia/Kolkata");
        }
    }

    /**
     * Create a new reservation
     */
    @Transactional
    public Reservation createReservation(Reservation reservation) {
        // Normalize timezone
        ZoneId zone = resolveZone(reservation.getTimeZone());
        if (reservation.getTimeZone() == null || reservation.getTimeZone().isBlank()) {
            reservation.setTimeZone(zone.getId());
        }

        // Validate reservation times against the reservation's local timezone clock
        if (reservation.getStartTime().isAfter(reservation.getEndTime())) {
            throw new InvalidReservationException("Start time must be before end time");
        }

        if (reservation.getStartTime().isBefore(LocalDateTime.now(zone).minusMinutes(5))) {
            throw new InvalidReservationException("Cannot create reservation in the past");
        }

        // Validate lab exists
        Lab lab = labService.getLabById(reservation.getLab().getId());
        reservation.setLab(lab);
        reservation.setLabName(lab.getName());

        // Check for overlapping reservations
        List<Reservation> overlapping = reservationRepository.findOverlappingReservations(
            lab.getId(),
            reservation.getStartTime(),
            reservation.getEndTime()
        );

        if (!overlapping.isEmpty()) {
            throw new InvalidReservationException(
                "Time slot conflicts with existing reservation(s) in " + lab.getName()
            );
        }

        Reservation created = reservationRepository.save(reservation);
        log.info("Created reservation for lab {} from {} to {}",
            lab.getName(), reservation.getStartTime(), reservation.getEndTime());
        return created;
    }

    /**
     * Get reservation by ID
     */
    public Reservation getReservationById(Long id) {
        return reservationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation", "id", id));
    }

    /**
     * Get all reservations
     */
    public List<Reservation> getAllReservations() {
        return reservationRepository.findAll();
    }

    /**
     * Get reservations for a lab
     */
    public List<Reservation> getReservationsForLab(Long labId) {
        return reservationRepository.findByLabId(labId);
    }

    /**
     * Get upcoming reservations for a lab
     */
    public List<Reservation> getUpcomingReservationsForLab(Long labId) {
        return reservationRepository.findUpcomingReservationsByLab(labId, LocalDateTime.now());
    }

    /**
     * Get active reservations (happening now)
     */
    public List<Reservation> getActiveReservations() {
        LocalDateTime now = LocalDateTime.now();
        return reservationRepository.findActiveReservations(now);
    }

    /**
     * Get next reservation for a lab after a specific time
     */
    public Reservation getNextReservation(Long labId, LocalDateTime after) {
        return reservationRepository.findNextReservation(labId, after)
                .orElse(null);
    }

    /**
     * Check if lab is available during time period
     */
    public boolean isLabAvailable(Long labId, LocalDateTime start, LocalDateTime end) {
        List<Reservation> overlapping = reservationRepository.findOverlappingReservations(
            labId, start, end
        );
        return overlapping.isEmpty();
    }

    /**
     * Update reservation
     */
    @Transactional
    public Reservation updateReservation(Long id, Reservation reservationUpdate) {
        Reservation reservation = getReservationById(id);

        // Validate times if changed
        LocalDateTime newStart = reservationUpdate.getStartTime() != null ?
            reservationUpdate.getStartTime() : reservation.getStartTime();
        LocalDateTime newEnd = reservationUpdate.getEndTime() != null ?
            reservationUpdate.getEndTime() : reservation.getEndTime();

        if (newStart.isAfter(newEnd)) {
            throw new InvalidReservationException("Start time must be before end time");
        }

        // Check for overlapping reservations (excluding current reservation)
        List<Reservation> overlapping = reservationRepository
            .findOverlappingReservationsExcluding(
                reservation.getLab().getId(),
                newStart,
                newEnd,
                id
            );

        if (!overlapping.isEmpty()) {
            throw new InvalidReservationException("Time slot conflicts with existing reservation(s)");
        }

        // Update fields
        if (reservationUpdate.getStartTime() != null) {
            reservation.setStartTime(reservationUpdate.getStartTime());
        }
        if (reservationUpdate.getEndTime() != null) {
            reservation.setEndTime(reservationUpdate.getEndTime());
        }
        if (reservationUpdate.getDescription() != null) {
            reservation.setDescription(reservationUpdate.getDescription());
        }
        if (reservationUpdate.getRecurring() != null) {
            reservation.setRecurring(reservationUpdate.getRecurring());
        }
        if (reservationUpdate.getDayOfWeek() != null) {
            reservation.setDayOfWeek(reservationUpdate.getDayOfWeek());
        }

        Reservation updated = reservationRepository.save(reservation);
        log.info("Updated reservation ID: {}", id);
        return updated;
    }

    /**
     * Delete reservation
     */
    @Transactional
    public void deleteReservation(Long id) {
        Reservation reservation = getReservationById(id);
        reservationRepository.delete(reservation);
        log.info("Deleted reservation ID: {} for lab {}", id, reservation.getLabName());
    }

    /**
     * Get reservations within a time range
     */
    public List<Reservation> getReservationsBetween(LocalDateTime start, LocalDateTime end) {
        return reservationRepository.findReservationsBetween(start, end);
    }

    public record LabScheduleConflict(
            LocalDateTime conflictStart,
            LocalDateTime conflictEnd,
            String description,
            boolean activeNow,
            long freeMinutesRemaining
    ) {}

    public record UpcomingLabSlot(
            Long labId,
            String labName,
            String description,
            Instant startTime,
            Instant endTime,
            boolean activeNow,
            boolean recurring
    ) {}

    /**
     * List active and upcoming reservation slots for a lab within lookaheadMs, with UTC Instants
     * derived from each reservation's IANA timezone.
     */
    public List<UpcomingLabSlot> getUpcomingSlotsForLab(Long labId, Instant fromInstant, long lookaheadMs) {
        if (labId == null || fromInstant == null) {
            return List.of();
        }
        Instant horizonInstant = fromInstant.plusMillis(Math.max(60_000L, lookaheadMs));
        List<Reservation> labReservations = reservationRepository.findByLabId(labId);
        List<UpcomingLabSlot> slots = new java.util.ArrayList<>();

        for (Reservation r : labReservations) {
            ZoneId zone = resolveZone(r.getTimeZone());
            String desc = (r.getDescription() != null && !r.getDescription().isBlank())
                    ? r.getDescription() : "Scheduled Class";
            String labName = r.getLabName() != null ? r.getLabName() : "Lab " + labId;

            if (!Boolean.TRUE.equals(r.getRecurring())) {
                Instant startInst = r.getStartTime().atZone(zone).toInstant();
                Instant endInst = r.getEndTime().atZone(zone).toInstant();
                if (endInst.isAfter(fromInstant) && startInst.isBefore(horizonInstant)) {
                    boolean activeNow = !fromInstant.isBefore(startInst) && fromInstant.isBefore(endInst);
                    slots.add(new UpcomingLabSlot(labId, labName, desc, startInst, endInst, activeNow, false));
                }
            } else if (r.getDayOfWeek() != null) {
                LocalTime startT = r.getStartTime().toLocalTime();
                LocalTime endT = r.getEndTime().toLocalTime();
                if (!endT.isAfter(startT)) {
                    continue;
                }
                LocalDate winStartDate = LocalDateTime.ofInstant(fromInstant, zone).toLocalDate();
                LocalDate winEndDate = LocalDateTime.ofInstant(horizonInstant, zone).toLocalDate();
                for (LocalDate d = winStartDate; !d.isAfter(winEndDate); d = d.plusDays(1)) {
                    if ((d.getDayOfWeek().getValue() % 7) != r.getDayOfWeek()) {
                        continue;
                    }
                    Instant startInst = LocalDateTime.of(d, startT).atZone(zone).toInstant();
                    Instant endInst = LocalDateTime.of(d, endT).atZone(zone).toInstant();
                    if (endInst.isAfter(fromInstant) && startInst.isBefore(horizonInstant)) {
                        boolean activeNow = !fromInstant.isBefore(startInst) && fromInstant.isBefore(endInst);
                        slots.add(new UpcomingLabSlot(labId, labName, desc, startInst, endInst, activeNow, true));
                    }
                }
            }
        }

        slots.sort(Comparator.comparing(UpcomingLabSlot::startTime));
        return slots;
    }

    /**
     * Find the earliest class reservation overlapping [startInstant, startInstant + durationMs)
     * in each reservation's own IANA timezone. Returns empty if the lab is free for the full duration.
     */
    public Optional<LabScheduleConflict> findConflictInWindow(Long labId, Instant startInstant, long durationMs) {
        if (labId == null || startInstant == null) {
            return Optional.empty();
        }
        long safeDurationMs = Math.max(60_000L, durationMs);
        Instant endInstant = startInstant.plusMillis(safeDurationMs);
        List<Reservation> labReservations = reservationRepository.findByLabId(labId);

        LabScheduleConflict earliest = null;
        for (Reservation r : labReservations) {
            ZoneId zone = resolveZone(r.getTimeZone());
            LocalDateTime winStart = LocalDateTime.ofInstant(startInstant, zone);
            LocalDateTime winEnd = LocalDateTime.ofInstant(endInstant, zone);
            Optional<LabScheduleConflict> match = evaluateConflict(r, winStart, winEnd);
            if (match.isPresent()) {
                LabScheduleConflict c = match.get();
                if (earliest == null || c.freeMinutesRemaining() < earliest.freeMinutesRemaining()
                        || (c.activeNow() && !earliest.activeNow())) {
                    earliest = c;
                }
            }
        }
        return Optional.ofNullable(earliest);
    }

    private Optional<LabScheduleConflict> evaluateConflict(Reservation r, LocalDateTime winStart, LocalDateTime winEnd) {
        String desc = (r.getDescription() != null && !r.getDescription().isBlank())
                ? r.getDescription() : "Scheduled Class";

        if (!Boolean.TRUE.equals(r.getRecurring())) {
            if (r.getStartTime().isBefore(winEnd) && r.getEndTime().isAfter(winStart)) {
                boolean activeNow = !winStart.isBefore(r.getStartTime()) && winStart.isBefore(r.getEndTime());
                long freeMins = activeNow ? 0L : Math.max(0L, Duration.between(winStart, r.getStartTime()).toMinutes());
                return Optional.of(new LabScheduleConflict(r.getStartTime(), r.getEndTime(), desc, activeNow, freeMins));
            }
            return Optional.empty();
        }

        if (r.getDayOfWeek() == null) {
            return Optional.empty();
        }
        LocalTime startT = r.getStartTime().toLocalTime();
        LocalTime endT = r.getEndTime().toLocalTime();
        if (!endT.isAfter(startT)) {
            return Optional.empty();
        }

        LocalDate startDate = winStart.toLocalDate();
        LocalDate endDate = winEnd.toLocalDate();
        for (LocalDate d = startDate; !d.isAfter(endDate); d = d.plusDays(1)) {
            if ((d.getDayOfWeek().getValue() % 7) != r.getDayOfWeek()) {
                continue;
            }
            LocalDateTime occStart = LocalDateTime.of(d, startT);
            LocalDateTime occEnd = LocalDateTime.of(d, endT);
            if (occStart.isBefore(winEnd) && occEnd.isAfter(winStart)) {
                boolean activeNow = !winStart.isBefore(occStart) && winStart.isBefore(occEnd);
                long freeMins = activeNow ? 0L : Math.max(0L, Duration.between(winStart, occStart).toMinutes());
                return Optional.of(new LabScheduleConflict(occStart, occEnd, desc, activeNow, freeMins));
            }
        }
        return Optional.empty();
    }

    /**
     * Check if a lab is blocked right now according to each reservation's IANA timezone.
     * Ensures cloud servers running in UTC evaluate local lab bookings accurately.
     */
    public boolean isLabBlockedNow(Long labId) {
        return isLabBlockedAtInstant(labId, Instant.now());
    }

    public boolean isLabBlockedAtInstant(Long labId, Instant instant) {
        if (labId == null || instant == null) {
            return false;
        }
        List<Reservation> labReservations = reservationRepository.findByLabId(labId);
        for (Reservation r : labReservations) {
            LocalDateTime localNow = LocalDateTime.ofInstant(instant, resolveZone(r.getTimeZone()));
            if (matchesReservationWindow(r, localNow)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Check if a lab is blocked at an explicit wall-clock LocalDateTime
     */
    public boolean isLabBlockedAt(Long labId, LocalDateTime checkTime) {
        if (labId == null || checkTime == null) {
            return false;
        }
        List<Reservation> labReservations = reservationRepository.findByLabId(labId);
        for (Reservation r : labReservations) {
            if (matchesReservationWindow(r, checkTime)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesReservationWindow(Reservation r, LocalDateTime checkTime) {
        if (Boolean.TRUE.equals(r.getRecurring())) {
            int dayVal = checkTime.getDayOfWeek().getValue() % 7; // 0=Sunday..6=Saturday
            if (r.getDayOfWeek() != null && r.getDayOfWeek().equals(dayVal)) {
                java.time.LocalTime checkLocalTime = checkTime.toLocalTime();
                java.time.LocalTime startT = r.getStartTime().toLocalTime();
                java.time.LocalTime endT = r.getEndTime().toLocalTime();
                return !checkLocalTime.isBefore(startT) && checkLocalTime.isBefore(endT);
            }
            return false;
        }
        return !checkTime.isBefore(r.getStartTime()) && checkTime.isBefore(r.getEndTime());
    }

    /**
     * Get all reservations belonging to labs within an organization
     */
    public List<Reservation> getReservationsByOrganization(Long organizationId) {
        return reservationRepository.findByLabOrganizationIdOrderByStartTimeAsc(organizationId);
    }

    /**
     * Get all reservations for labs managed by a faculty user
     */
    public List<Reservation> getReservationsByFaculty(Long facultyId) {
        return reservationRepository.findByLabFacultyIdOrderByStartTimeAsc(facultyId);
    }
}
