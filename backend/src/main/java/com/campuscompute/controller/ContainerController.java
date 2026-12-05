package com.campuscompute.controller;

import com.campuscompute.dto.ApiResponse;
import com.campuscompute.dto.ContainerRequest;
import com.campuscompute.entity.Container;
import com.campuscompute.service.ContainerService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for container management
 */
@RestController
@RequestMapping("/api/containers")
@RequiredArgsConstructor
@Slf4j
public class ContainerController {

    private final ContainerService containerService;

    /**
     * POST /api/containers
     * Create a new container request
     */
    @PostMapping
    public ResponseEntity<ApiResponse<Container>> createContainer(
        @Valid @RequestBody ContainerRequest request,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        log.info("Container creation request from user {}: {}", userId, request.getImage());
        
        try {
            Container container = containerService.createContainerRequest(
                userId,
                request.getImage(),
                request.getCpuCores(),
                request.getRamBytes(),
                request.getDiskBytes(),
                request.getLifetimeMs(),
                request.getPorts(),
                request.getEnvironment(),
                request.getCommand()
            );
            
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Container request created", container));
                
        } catch (IllegalArgumentException e) {
            log.error("Container creation failed: {}", e.getMessage());
            return ResponseEntity.badRequest()
                .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * GET /api/containers
     * Get all containers for current user
     */
    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<ApiResponse<List<Container>>> getUserContainers(HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        log.info("Fetching containers for user {}", userId);
        
        List<Container> containers = containerService.getContainersByUser(userId);
        return ResponseEntity.ok(ApiResponse.success(containers));
    }

    /**
     * GET /api/containers/{id}
     * Get container by ID
     */
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Container>> getContainer(
        @PathVariable Long id,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");
        log.info("Fetching container {} for user {} (role: {}, org: {})", id, userId, role, organizationId);
        
        return containerService.getContainerById(id)
            .map(container -> {
                // Check ownership or org admin permission
                if (!hasPermission(container, userId, role, organizationId)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .<ApiResponse<Container>>body(ApiResponse.error("Access denied"));
                }
                return ResponseEntity.ok(ApiResponse.success(container));
            })
            .orElse(ResponseEntity.notFound().build());
    }

    /**
     * DELETE /api/containers/{id}
     * Stop and delete a container
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<String>> deleteContainer(
        @PathVariable Long id,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");
        log.info("Deleting container {} by user {} (role: {}, org: {})", id, userId, role, organizationId);
        
        try {
            Container container = containerService.getContainerById(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found"));
            
            // Check ownership or org admin permission
            if (!hasPermission(container, userId, role, organizationId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Access denied"));
            }
            
            containerService.deleteContainer(id);
            
            return ResponseEntity.ok(
                ApiResponse.success("Container deleted successfully", null)
            );
            
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * POST /api/containers/{id}/stop
     * Stop a running container
     */
    @PostMapping("/{id}/stop")
    @Transactional(readOnly = true)
    public ResponseEntity<ApiResponse<Container>> stopContainer(
        @PathVariable Long id,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");
        log.info("Stopping container {} by user {} (role: {}, org: {})", id, userId, role, organizationId);
        
        try {
            Container container = containerService.getContainerById(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found"));
            
            // Check ownership or org admin permission
            if (!hasPermission(container, userId, role, organizationId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Access denied"));
            }
            
            Container stoppedContainer = containerService.stopContainer(id);
            
            return ResponseEntity.ok(
                ApiResponse.success("Container stopped", stoppedContainer)
            );
            
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * POST /api/containers/{id}/restart
     * Restart a stopped container
     */
    @PostMapping("/{id}/restart")
    public ResponseEntity<ApiResponse<Container>> restartContainer(
        @PathVariable Long id,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");
        log.info("Restarting container {} by user {} (role: {}, org: {})", id, userId, role, organizationId);
        
        try {
            Container container = containerService.getContainerById(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found"));
            
            // Check ownership or org admin permission
            if (!hasPermission(container, userId, role, organizationId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Access denied"));
            }
            
            Container restartedContainer = containerService.restartContainer(id);
            
            return ResponseEntity.ok(
                ApiResponse.success("Container restarted", restartedContainer)
            );
            
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest()
                .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Check if user has permission to manage container (owner or organization admin)
     */
    private boolean hasPermission(Container container, Long userId, String role, Long organizationId) {
        if ("ROOT".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role)) {
            return true;
        }
        if (container.getUser() != null && container.getUser().getId().equals(userId)) {
            return true;
        }
        if ("ORG_ADMIN".equalsIgnoreCase(role) && organizationId != null) {
            if (container.getUser() != null && container.getUser().getOrganization() != null) {
                return organizationId.equals(container.getUser().getOrganization().getId());
            }
            if (container.getDevice() != null && container.getDevice().getOrganization() != null) {
                return organizationId.equals(container.getDevice().getOrganization().getId());
            }
        }
        return false;
    }

    /**
     * GET /api/containers/running
     * Get all running containers for current user
     */
    @GetMapping("/running")
    public ResponseEntity<ApiResponse<List<Container>>> getRunningContainers(HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        log.info("Fetching running containers for user {}", userId);
        
        List<Container> containers = containerService.getRunningContainersByUser(userId);
        return ResponseEntity.ok(ApiResponse.success(containers));
    }

    /**
     * POST /api/containers/{id}/expose/{port}
     * Open a public HTTPS quick tunnel for a container port via cloudflared
     */
    @PostMapping("/{id}/expose/{port}")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> exposePort(
        @PathVariable Long id,
        @PathVariable int port,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");

        if (port < 1 || port > 65535) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Port must be between 1 and 65535"));
        }

        try {
            Container container = containerService.getContainerByIdWithRelationships(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found"));
            if (!hasPermission(container, userId, role, organizationId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
            }

            String url = containerService.exposePort(id, port);
            return ResponseEntity.ok(ApiResponse.success("Public web URL ready", java.util.Map.of(
                "containerId", id,
                "port", port,
                "url", url
            )));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * DELETE /api/containers/{id}/expose/{port}
     * Close a public HTTPS quick tunnel for a container port
     */
    @DeleteMapping("/{id}/expose/{port}")
    public ResponseEntity<ApiResponse<String>> closeExposedPort(
        @PathVariable Long id,
        @PathVariable int port,
        HttpServletRequest httpRequest
    ) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        String role = (String) httpRequest.getAttribute("role");
        Long organizationId = (Long) httpRequest.getAttribute("organizationId");

        try {
            Container container = containerService.getContainerByIdWithRelationships(id)
                .orElseThrow(() -> new IllegalArgumentException("Container not found"));
            if (!hasPermission(container, userId, role, organizationId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Access denied"));
            }

            containerService.closeExposedPort(id, port);
            return ResponseEntity.ok(ApiResponse.success("Tunnel closed", null));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * GET /api/containers/stats
     * Get user's resource usage statistics
     */
    @GetMapping("/stats")
    public ResponseEntity<ApiResponse<ContainerService.UserResourceUsage>> getResourceStats(HttpServletRequest httpRequest) {
        Long userId = (Long) httpRequest.getAttribute("userId");
        log.info("Fetching resource stats for user {}", userId);
        
        ContainerService.UserResourceUsage usage = containerService.getUserResourceUsage(userId);
        return ResponseEntity.ok(ApiResponse.success(usage));
    }
}
