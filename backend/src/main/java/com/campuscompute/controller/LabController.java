package com.campuscompute.controller;

import com.campuscompute.dto.ApiResponse;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.service.LabService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for lab management (Organization Admin & Platform Admin)
 */
@RestController
@RequestMapping("/api/admin/labs")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasAnyRole('ADMIN', 'ORG_ADMIN', 'ROOT')")
public class LabController {

    private final LabService labService;

    private boolean isOrgScoped(HttpServletRequest request) {
        String role = (String) request.getAttribute("role");
        return "ORG_ADMIN".equalsIgnoreCase(role);
    }

    private Long getOrgId(HttpServletRequest request) {
        return (Long) request.getAttribute("organizationId");
    }

    private boolean hasLabAccess(Lab lab, HttpServletRequest request) {
        if (!isOrgScoped(request)) {
            return true;
        }
        Long orgId = getOrgId(request);
        return orgId != null && lab.getOrganization() != null && orgId.equals(lab.getOrganization().getId());
    }

    /**
     * GET /api/admin/labs
     * Get all labs (org-scoped for ORG_ADMIN)
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<Lab>>> getAllLabs(
            @RequestParam(required = false) Boolean activeOnly,
            @RequestParam(required = false) String department,
            HttpServletRequest request) {

        List<Lab> labs;
        if (isOrgScoped(request) && getOrgId(request) != null) {
            labs = labService.getLabsByOrganization(getOrgId(request));
            if (Boolean.TRUE.equals(activeOnly)) {
                labs = labs.stream().filter(l -> Boolean.TRUE.equals(l.getIsActive())).toList();
            }
            if (department != null && !department.isBlank()) {
                labs = labs.stream().filter(l -> department.equalsIgnoreCase(l.getDepartment())).toList();
            }
        } else if (department != null) {
            labs = labService.getLabsByDepartment(department);
        } else if (Boolean.TRUE.equals(activeOnly)) {
            labs = labService.getActiveLabs();
        } else {
            labs = labService.getAllLabs();
        }

        return ResponseEntity.ok(ApiResponse.success(labs));
    }

    /**
     * GET /api/admin/labs/{id}
     * Get lab by ID
     */
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Lab>> getLabById(@PathVariable Long id, HttpServletRequest request) {
        Lab lab = labService.getLabById(id);
        if (!hasLabAccess(lab, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        return ResponseEntity.ok(ApiResponse.success(lab));
    }

    /**
     * POST /api/admin/labs
     * Create a new lab and assign it to a managing lab faculty
     */
    @PostMapping
    public ResponseEntity<ApiResponse<Lab>> createLab(@Valid @RequestBody CreateLabRequest body, HttpServletRequest request) {
        log.info("Creating new lab: {} (facultyId: {})", body.getName(), body.getFacultyId());
        try {
            Long orgId = isOrgScoped(request) ? getOrgId(request) : null;
            Lab lab = new Lab();
            lab.setName(body.getName().trim());
            lab.setBuilding(body.getBuilding());
            lab.setRoom(body.getRoom());
            lab.setDepartment(body.getDepartment());
            lab.setDescription(body.getDescription());
            lab.setCapacity(body.getCapacity());
            lab.setIsActive(true);

            Lab created = labService.createLabForOrganization(lab, orgId, body.getFacultyId());
            return ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(ApiResponse.success("Lab created successfully", created));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    @Data
    public static class CreateLabRequest {
        @NotBlank(message = "Lab name is required")
        private String name;
        private String building;
        private String room;
        private String department;
        private String description;
        private Integer capacity;
        @NotNull(message = "A lab faculty member must be assigned when creating a lab")
        private Long facultyId;
    }

    /**
     * PUT /api/admin/labs/{id}
     * Update lab
     */
    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<Lab>> updateLab(
            @PathVariable Long id,
            @Valid @RequestBody Lab lab,
            HttpServletRequest request) {

        Lab existing = labService.getLabById(id);
        if (!hasLabAccess(existing, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        log.info("Updating lab ID: {}", id);
        Lab updated = labService.updateLab(id, lab);
        return ResponseEntity.ok(ApiResponse.success("Lab updated successfully", updated));
    }

    /**
     * DELETE /api/admin/labs/{id}
     * Delete lab
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteLab(@PathVariable Long id, HttpServletRequest request) {
        Lab existing = labService.getLabById(id);
        if (!hasLabAccess(existing, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        log.info("Deleting lab ID: {}", id);
        try {
            labService.deleteLab(id);
            return ResponseEntity.ok(ApiResponse.success("Lab deleted successfully", null));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * PATCH /api/admin/labs/{id}/enable
     * Enable lab
     */
    @PatchMapping("/{id}/enable")
    public ResponseEntity<ApiResponse<Lab>> enableLab(@PathVariable Long id, HttpServletRequest request) {
        Lab existing = labService.getLabById(id);
        if (!hasLabAccess(existing, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        log.info("Enabling lab ID: {}", id);
        Lab lab = labService.enableLab(id);
        return ResponseEntity.ok(ApiResponse.success("Lab enabled successfully", lab));
    }

    /**
     * PATCH /api/admin/labs/{id}/disable
     * Disable lab
     */
    @PatchMapping("/{id}/disable")
    public ResponseEntity<ApiResponse<Lab>> disableLab(@PathVariable Long id, HttpServletRequest request) {
        Lab existing = labService.getLabById(id);
        if (!hasLabAccess(existing, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        log.info("Disabling lab ID: {}", id);
        Lab lab = labService.disableLab(id);
        return ResponseEntity.ok(ApiResponse.success("Lab disabled successfully", lab));
    }

    /**
     * PUT /api/admin/labs/{labId}/devices/{deviceId}
     * Assign a compute device to a lab
     */
    @PutMapping("/{labId}/devices/{deviceId}")
    public ResponseEntity<ApiResponse<Device>> assignDeviceToLab(
            @PathVariable Long labId,
            @PathVariable Long deviceId,
            HttpServletRequest request) {
        try {
            Long orgId = isOrgScoped(request) ? getOrgId(request) : null;
            Device updated = labService.assignDeviceToLab(labId, deviceId, orgId);
            return ResponseEntity.ok(ApiResponse.success("Device assigned to lab successfully", updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/admin/labs/devices/{deviceId}
     * Remove a device from its assigned lab
     */
    @DeleteMapping({"/devices/{deviceId}", "/{labId}/devices/{deviceId}"})
    public ResponseEntity<ApiResponse<Device>> unassignDeviceFromLab(
            @PathVariable Long deviceId,
            @PathVariable(required = false) Long labId,
            HttpServletRequest request) {
        try {
            Long orgId = isOrgScoped(request) ? getOrgId(request) : null;
            Device updated = labService.unassignDeviceFromLab(deviceId, orgId);
            return ResponseEntity.ok(ApiResponse.success("Device removed from lab successfully", updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * PUT /api/admin/labs/{labId}/faculty/{facultyId}
     * Assign (or reassign) a lab faculty user to a lab
     */
    @PutMapping("/{labId}/faculty/{facultyId}")
    public ResponseEntity<ApiResponse<Lab>> assignFacultyToLab(
            @PathVariable Long labId,
            @PathVariable Long facultyId,
            HttpServletRequest request) {
        try {
            Long orgId = isOrgScoped(request) ? getOrgId(request) : null;
            Lab updated = labService.assignFacultyToLab(labId, facultyId, orgId);
            return ResponseEntity.ok(ApiResponse.success("Faculty assigned to lab successfully", updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/admin/labs/{labId}/faculty
     * Remove assigned faculty from a lab
     */
    @DeleteMapping("/{labId}/faculty")
    public ResponseEntity<ApiResponse<Lab>> removeFacultyFromLab(
            @PathVariable Long labId,
            HttpServletRequest request) {
        try {
            Long orgId = isOrgScoped(request) ? getOrgId(request) : null;
            Lab updated = labService.assignFacultyToLab(labId, null, orgId);
            return ResponseEntity.ok(ApiResponse.success("Faculty removed from lab successfully", updated));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * GET /api/admin/labs/{id}/devices/count
     * Get active device count for lab
     */
    @GetMapping("/{id}/devices/count")
    public ResponseEntity<ApiResponse<Long>> getActiveDeviceCount(@PathVariable Long id, HttpServletRequest request) {
        Lab existing = labService.getLabById(id);
        if (!hasLabAccess(existing, request)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
        }
        long count = labService.getActiveDeviceCount(id);
        return ResponseEntity.ok(ApiResponse.success(count));
    }
}
