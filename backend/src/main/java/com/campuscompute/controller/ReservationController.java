package com.campuscompute.controller;

import com.campuscompute.dto.ApiResponse;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Reservation;
import com.campuscompute.service.LabService;
import com.campuscompute.service.ReservationService;
import jakarta.servlet.http.HttpServletRequest;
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
 * Read-only schedule overview for Admins.
 * Only Lab Faculty create/delete schedules via FacultyController (/api/faculty/reservations).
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
     * Read-only list of reservations (optionally filtered by labId, org-scoped for ORG_ADMIN)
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
        private String timeZone;
    }
}
