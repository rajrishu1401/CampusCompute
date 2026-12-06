package com.campuscompute.controller;

import com.campuscompute.dto.ApiResponse;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Reservation;
import com.campuscompute.exception.InvalidReservationException;
import com.campuscompute.service.LabService;
import com.campuscompute.service.ReservationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * REST controller for lab schedule / class reservations
 */
@RestController
@RequestMapping("/api/admin/reservations")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasAnyRole('ADMIN', 'ORG_ADMIN', 'ROOT')")
public class ReservationController {

    private final ReservationService reservationService;
    private final LabService labService;

    private boolean hasLabAccess(Lab lab, HttpServletRequest request) {
        String role = (String) request.getAttribute("role");
        if (!"ORG_ADMIN".equalsIgnoreCase(role)) {
            return true;
        }
        Long orgId = (Long) request.getAttribute("organizationId");
        return orgId != null && lab != null && lab.getOrganization() != null
                && orgId.equals(lab.getOrganization().getId());
    }

    /**
     * GET /api/admin/reservations
     * List reservations (optionally filtered by labId, org-scoped for ORG_ADMIN)
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<Reservation>>> getReservations(
            @RequestParam(required = false) Long labId,
            HttpServletRequest request) {

        if (labId != null) {
            Lab lab = labService.getLabById(labId);
            if (!hasLabAccess(lab, request)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
            }
            return ResponseEntity.ok(ApiResponse.success(reservationService.getReservationsForLab(labId)));
        }

        String role = (String) request.getAttribute("role");
        Long orgId = (Long) request.getAttribute("organizationId");
        List<Reservation> reservations = ("ORG_ADMIN".equalsIgnoreCase(role) && orgId != null)
                ? reservationService.getReservationsByOrganization(orgId)
                : reservationService.getAllReservations();

        return ResponseEntity.ok(ApiResponse.success(reservations));
    }

    /**
     * POST /api/admin/reservations
     * Create a new lab schedule / class reservation
     */
    @PostMapping
    public ResponseEntity<ApiResponse<Reservation>> createReservation(
            @Valid @RequestBody CreateReservationRequest body,
            HttpServletRequest request) {

        try {
            Lab lab = labService.getLabById(body.getLabId());
            if (!hasLabAccess(lab, request)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
            }

            Reservation reservation = new Reservation();
            reservation.setLab(lab);
            reservation.setLabName(lab.getName());
            reservation.setStartTime(body.getStartTime());
            reservation.setEndTime(body.getEndTime());
            reservation.setDescription(body.getDescription());
            reservation.setRecurring(Boolean.TRUE.equals(body.getRecurring()));
            reservation.setDayOfWeek(body.getDayOfWeek());

            Reservation created = reservationService.createReservation(reservation);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.success("Reservation created successfully", created));
        } catch (InvalidReservationException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/admin/reservations/{id}
     * Delete a reservation
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteReservation(
            @PathVariable Long id,
            HttpServletRequest request) {

        Reservation existing = reservationService.getReservationById(id);
        if (!hasLabAccess(existing.getLab(), request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }

        reservationService.deleteReservation(id);
        return ResponseEntity.ok(ApiResponse.success("Reservation deleted successfully", null));
    }

    @Data
    public static class CreateReservationRequest {
        @NotNull(message = "Lab ID is required")
        private Long labId;

        @NotNull(message = "Start time is required")
        private LocalDateTime startTime;

        @NotNull(message = "End time is required")
        private LocalDateTime endTime;

        private String description;
        private Boolean recurring = false;
        private Integer dayOfWeek;
    }
}
