package com.campuscompute.controller;

import com.campuscompute.dto.*;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.User;
import com.campuscompute.service.OrganizationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST controller for organization management endpoints
 */
@RestController
@RequestMapping("/api/organizations")
@RequiredArgsConstructor
@Slf4j
public class OrganizationController {

    private final OrganizationService organizationService;
    private final com.campuscompute.service.ContainerService containerService;

    /**
     * POST /api/organizations/register
     * Register a new organization (Public endpoint)
     */
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<Organization>> registerOrganization(
        @Valid @RequestBody OrganizationRegisterRequest request
    ) {
        log.info("Organization registration request: {}", request.getCode());

        try {
            Organization organization = organizationService.registerOrganization(request);
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Organization registered successfully", organization));

        } catch (IllegalArgumentException e) {
            log.error("Registration failed: {}", e.getMessage());
            return ResponseEntity.badRequest()
                .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * GET /api/organizations/me
     * Get current user's organization details
     */
    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('ORG_ADMIN', 'STUDENT')")
    public ResponseEntity<ApiResponse<Organization>> getCurrentOrganization(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            Organization organization = organizationService.getOrganizationById(orgId);
            return ResponseEntity.ok(
                ApiResponse.success("Organization retrieved successfully", organization)
            );

        } catch (Exception e) {
            log.error("Error fetching organization: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch organization"));
        }
    }

    /**
     * PUT /api/organizations/me
     * Update current organization details (ORG_ADMIN only)
     */
    @PutMapping("/me")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Organization>> updateOrganization(
        HttpServletRequest request,
        @RequestBody Organization updatedOrg
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            Organization organization = organizationService.updateOrganization(orgId, updatedOrg);
            return ResponseEntity.ok(
                ApiResponse.success("Organization updated successfully", organization)
            );

        } catch (Exception e) {
            log.error("Error updating organization: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to update organization"));
        }
    }

    /**
     * POST /api/organizations/devices/token
     * Generate device enrollment token (ORG_ADMIN only)
     */
    @PostMapping("/devices/token")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<EnrollmentTokenResponse>> generateEnrollmentToken(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            EnrollmentTokenResponse response = organizationService.generateEnrollmentToken(orgId);
            return ResponseEntity.ok(
                ApiResponse.success("Enrollment token generated successfully", response)
            );

        } catch (Exception e) {
            log.error("Error generating enrollment token: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to generate enrollment token"));
        }
    }

    /**
     * POST /api/organizations/students/upload
     * Bulk upload students via CSV (ORG_ADMIN only)
     */
    @PostMapping("/students/upload")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> bulkUploadStudents(
        HttpServletRequest request,
        @Valid @RequestBody StudentBulkUploadRequest uploadRequest
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            Map<String, Object> result = organizationService.bulkRegisterStudents(orgId, uploadRequest);

            return ResponseEntity.ok(
                ApiResponse.success("Students processed successfully", result)
            );

        } catch (Exception e) {
            log.error("Error uploading students: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to upload students"));
        }
    }

    /**
     * GET /api/organizations
     * Get all organizations (ROOT only)
     */
    @GetMapping
    @PreAuthorize("hasRole('ROOT')")
    public ResponseEntity<ApiResponse<List<Organization>>> getAllOrganizations() {
        try {
            List<Organization> organizations = organizationService.getAllOrganizations();
            return ResponseEntity.ok(
                ApiResponse.success("Organizations retrieved successfully", organizations)
            );

        } catch (Exception e) {
            log.error("Error fetching organizations: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch organizations"));
        }
    }

    /**
     * GET /api/organizations/{id}
     * Get organization by ID (ROOT only)
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ROOT')")
    public ResponseEntity<ApiResponse<Organization>> getOrganizationById(@PathVariable Long id) {
        try {
            Organization organization = organizationService.getOrganizationById(id);
            return ResponseEntity.ok(
                ApiResponse.success("Organization retrieved successfully", organization)
            );

        } catch (Exception e) {
            log.error("Error fetching organization: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("Organization not found"));
        }
    }

    /**
     * GET /api/organizations/stats
     * Get organization statistics (ORG_ADMIN only)
     */
    @GetMapping("/stats")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<com.campuscompute.dto.OrganizationStatsResponse>> getOrganizationStats(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            com.campuscompute.dto.OrganizationStatsResponse stats = organizationService.getOrganizationStats(orgId);
            return ResponseEntity.ok(
                ApiResponse.success("Statistics retrieved successfully", stats)
            );

        } catch (Exception e) {
            log.error("Error fetching statistics: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch statistics"));
        }
    }

    /**
     * GET /api/organizations/devices
     * Get organization's devices with details (ORG_ADMIN only)
     */
    @GetMapping("/devices")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<java.util.List<com.campuscompute.dto.DeviceDetailsResponse>>> getOrganizationDevices(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            java.util.List<com.campuscompute.dto.DeviceDetailsResponse> devices = 
                organizationService.getOrganizationDevicesWithStats(orgId);

            return ResponseEntity.ok(
                ApiResponse.success("Devices retrieved successfully", devices)
            );

        } catch (Exception e) {
            log.error("Error fetching devices: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch devices"));
        }
    }

    /**
     * GET /api/organizations/students
     * Get organization's students with details (ORG_ADMIN only)
     */
    @GetMapping("/students")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<java.util.List<com.campuscompute.dto.StudentDetailsResponse>>> getOrganizationStudents(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            java.util.List<com.campuscompute.dto.StudentDetailsResponse> students = 
                organizationService.getOrganizationStudentsWithStats(orgId);

            return ResponseEntity.ok(
                ApiResponse.success("Students retrieved successfully", students)
            );

        } catch (Exception e) {
            log.error("Error fetching students: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch students"));
        }
    }

    /**
     * DELETE /api/organizations/devices/{deviceId}
     * Delete an organization device (ORG_ADMIN only)
     */
    @DeleteMapping("/devices/{deviceId}")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deleteOrganizationDevice(
        HttpServletRequest request,
        @PathVariable Long deviceId
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");

            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            organizationService.deleteOrganizationDevice(orgId, deviceId);

            return ResponseEntity.ok(
                ApiResponse.success("Device deleted successfully", null)
            );

        } catch (com.campuscompute.exception.ResourceNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            log.error("Error deleting device: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to delete device: " + e.getMessage()));
        }
    }

    /**
     * GET /api/organizations/containers
     * Get all containers in the organization (ORG_ADMIN only)
     */
    @GetMapping("/containers")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<java.util.List<com.campuscompute.entity.Container>>> getOrganizationContainers(
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");
            if (orgId == null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("No organization associated with user"));
            }

            java.util.List<com.campuscompute.entity.Container> containers = organizationService.getOrganizationContainers(orgId);
            return ResponseEntity.ok(ApiResponse.success("Containers retrieved successfully", containers));
        } catch (Exception e) {
            log.error("Error fetching organization containers: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to fetch containers: " + e.getMessage()));
        }
    }

    /**
     * POST /api/organizations/containers/{id}/stop
     * Stop a container in the organization (ORG_ADMIN only)
     */
    @PostMapping("/containers/{id}/stop")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<com.campuscompute.entity.Container>> stopOrganizationContainer(
        @PathVariable Long id,
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");
            com.campuscompute.entity.Container container = containerService.getContainerById(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found: " + id));

            if (container.getUser() == null || container.getUser().getOrganization() == null 
                || !orgId.equals(container.getUser().getOrganization().getId())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Container does not belong to your organization"));
            }

            com.campuscompute.entity.Container stopped = containerService.stopContainer(id);
            return ResponseEntity.ok(ApiResponse.success("Container stopped successfully", stopped));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            log.error("Error stopping container {}: {}", id, e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to stop container: " + e.getMessage()));
        }
    }

    /**
     * DELETE /api/organizations/containers/{id}
     * Delete a container in the organization (ORG_ADMIN only)
     */
    @DeleteMapping("/containers/{id}")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deleteOrganizationContainer(
        @PathVariable Long id,
        HttpServletRequest request
    ) {
        try {
            Long orgId = (Long) request.getAttribute("organizationId");
            com.campuscompute.entity.Container container = containerService.getContainerById(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found: " + id));

            if (container.getUser() == null || container.getUser().getOrganization() == null 
                || !orgId.equals(container.getUser().getOrganization().getId())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Container does not belong to your organization"));
            }

            containerService.deleteContainer(id);
            return ResponseEntity.ok(ApiResponse.success("Container deleted successfully", null));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            log.error("Error deleting container {}: {}", id, e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("Failed to delete container: " + e.getMessage()));
        }
    }

    /**
     * GET /api/organizations/faculty
     * Get all lab faculty members and their assigned labs (ORG_ADMIN only)
     */
    @GetMapping("/faculty")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getOrganizationFaculty(HttpServletRequest request) {
        Long orgId = (Long) request.getAttribute("organizationId");
        if (orgId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("No organization associated with user"));
        }
        return ResponseEntity.ok(ApiResponse.success(
            "Faculty members retrieved successfully",
            organizationService.getOrganizationFacultyWithLabs(orgId)
        ));
    }

    /**
     * POST /api/organizations/faculty
     * Create a single lab faculty account (ORG_ADMIN only)
     */
    @PostMapping("/faculty")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createOrganizationFaculty(
        HttpServletRequest request,
        @RequestBody Map<String, String> body
    ) {
        Long orgId = (Long) request.getAttribute("organizationId");
        if (orgId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("No organization associated with user"));
        }
        try {
            Map<String, Object> created = organizationService.createFacultyMember(
                orgId,
                body.get("facultyId"),
                body.get("email"),
                body.get("fullName"),
                body.get("department"),
                body.get("password")
            );
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Lab faculty created successfully", created));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * POST /api/organizations/faculty/upload
     * Bulk upload lab faculty members via CSV (ORG_ADMIN only)
     */
    @PostMapping("/faculty/upload")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> bulkUploadFaculty(
        HttpServletRequest request,
        @Valid @RequestBody StudentBulkUploadRequest uploadRequest
    ) {
        Long orgId = (Long) request.getAttribute("organizationId");
        if (orgId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("No organization associated with user"));
        }
        Map<String, Object> result = organizationService.bulkRegisterFaculty(orgId, uploadRequest);
        return ResponseEntity.ok(ApiResponse.success("Faculty processed successfully", result));
    }

    /**
     * DELETE /api/organizations/faculty/{facultyId}
     * Remove a lab faculty member and detach their labs (ORG_ADMIN only)
     */
    @DeleteMapping("/faculty/{facultyId}")
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<ApiResponse<Void>> deleteOrganizationFaculty(
        HttpServletRequest request,
        @PathVariable Long facultyId
    ) {
        Long orgId = (Long) request.getAttribute("organizationId");
        if (orgId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("No organization associated with user"));
        }
        try {
            organizationService.deleteOrganizationFaculty(orgId, facultyId);
            return ResponseEntity.ok(ApiResponse.success("Lab faculty deleted successfully", null));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }
}
