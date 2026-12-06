package com.campuscompute.controller;

import com.campuscompute.dto.ApiResponse;
import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Reservation;
import com.campuscompute.exception.InvalidReservationException;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.LabRepository;
import com.campuscompute.service.ContainerService;
import com.campuscompute.service.LabService;
import com.campuscompute.service.ReservationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * REST controller for Lab Faculty self-service portal.
 * Faculty users view their assigned labs/devices and manage class booking windows.
 */
@RestController
@RequestMapping("/api/faculty")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasRole('FACULTY')")
public class FacultyController {

    private final LabRepository labRepository;
    private final DeviceRepository deviceRepository;
    private final LabService labService;
    private final ReservationService reservationService;
    private final ContainerService containerService;

    /**
     * GET /api/faculty/labs
     * Return labs assigned to the authenticated faculty member along with device telemetry and block status.
     */
    @GetMapping("/labs")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getAssignedLabs(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        List<Lab> labs = labRepository.findByFacultyId(userId);
        LocalDateTime now = LocalDateTime.now();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Lab lab : labs) {
            List<Device> devices = deviceRepository.findByLabId(lab.getId());
            List<Map<String, Object>> deviceSummaries = devices.stream().map(d -> {
                Map<String, Object> m = new HashMap<>();
                m.put("id", d.getId());
                m.put("hostname", d.getHostname());
                m.put("status", d.getStatus().name());
                m.put("totalCpuCores", d.getTotalCpuCores());
                m.put("usedCpuCores", d.getUsedCpuCores());
                m.put("totalRamBytes", d.getTotalRamBytes());
                m.put("usedRamBytes", d.getUsedRamBytes());
                return m;
            }).toList();

            Map<String, Object> item = new HashMap<>();
            item.put("id", lab.getId());
            item.put("name", lab.getName());
            item.put("building", lab.getBuilding());
            item.put("room", lab.getRoom());
            item.put("department", lab.getDepartment());
            item.put("description", lab.getDescription());
            item.put("capacity", lab.getCapacity());
            item.put("isActive", lab.getIsActive());
            item.put("currentlyBlocked", reservationService.isLabBlockedNow(lab.getId()));
            item.put("deviceCount", devices.size());
            item.put("devices", deviceSummaries);
            result.add(item);
        }

        return ResponseEntity.ok(ApiResponse.success(result));
    }

    /**
     * GET /api/faculty/reservations
     * List reservations for all labs assigned to the authenticated faculty member.
     */
    @GetMapping("/reservations")
    public ResponseEntity<ApiResponse<List<Reservation>>> getMyLabReservations(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        return ResponseEntity.ok(ApiResponse.success(reservationService.getReservationsByFaculty(userId)));
    }

    /**
     * POST /api/faculty/reservations
     * Add a reservation window for an assigned lab (strictly blocks resource allocation during this time).
     */
    @PostMapping("/reservations")
    public ResponseEntity<ApiResponse<Reservation>> createReservation(
            @Valid @RequestBody ReservationController.CreateReservationRequest body,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        try {
            Lab lab = labService.getLabById(body.getLabId());
            if (lab.getFaculty() == null || !userId.equals(lab.getFaculty().getId())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(ApiResponse.error("You are not assigned to manage this lab"));
            }

            Reservation reservation = new Reservation();
            reservation.setLab(lab);
            reservation.setLabName(lab.getName());
            reservation.setStartTime(body.getStartTime());
            reservation.setEndTime(body.getEndTime());
            reservation.setDescription(body.getDescription());
            reservation.setRecurring(Boolean.TRUE.equals(body.getRecurring()));
            reservation.setDayOfWeek(body.getDayOfWeek());
            if (body.getTimeZone() != null && !body.getTimeZone().isBlank()) {
                reservation.setTimeZone(body.getTimeZone().trim());
            }

            Reservation created = reservationService.createReservation(reservation);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.success("Lab reservation added; cluster allocations blocked during this window", created));
        } catch (InvalidReservationException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/faculty/reservations/{id}
     * Cancel/remove a reservation window from an assigned lab.
     */
    @DeleteMapping("/reservations/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteReservation(
            @PathVariable Long id,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        Reservation existing = reservationService.getReservationById(id);
        if (existing.getLab() == null || existing.getLab().getFaculty() == null
                || !userId.equals(existing.getLab().getFaculty().getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("You are not assigned to manage this reservation"));
        }

        reservationService.deleteReservation(id);
        return ResponseEntity.ok(ApiResponse.success("Reservation removed", null));
    }

    /**
     * GET /api/faculty/containers
     * List containers running or created on devices belonging to labs assigned to this faculty member.
     */
    @GetMapping("/containers")
    public ResponseEntity<ApiResponse<List<Container>>> getAssignedLabContainers(HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        return ResponseEntity.ok(ApiResponse.success(containerService.getContainersForFacultyLabs(userId)));
    }

    /**
     * POST /api/faculty/containers/{id}/stop
     * Stop a running container hosted on one of this faculty member's lab devices.
     */
    @PostMapping("/containers/{id}/stop")
    public ResponseEntity<ApiResponse<Container>> stopAssignedLabContainer(
            @PathVariable Long id,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        String role = (String) request.getAttribute("role");
        Long orgId = (Long) request.getAttribute("organizationId");

        try {
            Container container = containerService.getContainerByIdWithRelationships(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found: " + id));
            if (!containerService.hasAccess(container, userId, role != null ? role : "FACULTY", orgId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Container does not belong to any device in your assigned labs"));
            }

            Container stopped = containerService.stopContainer(id);
            return ResponseEntity.ok(ApiResponse.success("Container stopped successfully", stopped));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/faculty/containers/{id}
     * Delete a container hosted on one of this faculty member's lab devices.
     */
    @DeleteMapping("/containers/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteAssignedLabContainer(
            @PathVariable Long id,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        String role = (String) request.getAttribute("role");
        Long orgId = (Long) request.getAttribute("organizationId");

        try {
            Container container = containerService.getContainerByIdWithRelationships(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found: " + id));
            if (!containerService.hasAccess(container, userId, role != null ? role : "FACULTY", orgId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Container does not belong to any device in your assigned labs"));
            }

            containerService.deleteContainer(id);
            return ResponseEntity.ok(ApiResponse.success("Container deleted successfully", null));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }
}
