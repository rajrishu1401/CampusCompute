package com.campuscompute.service;

import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.User;
import com.campuscompute.repository.ContainerRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Service for container lifecycle management
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ContainerService {

    private final ContainerRepository containerRepository;
    private final DeviceService deviceService;
    private final UserService userService;
    private final QuotaService quotaService;
    private final SchedulerService schedulerService;
    private final com.campuscompute.websocket.WebSocketSessionManager webSocketSessionManager;
    private final com.campuscompute.websocket.AgentWebSocketHandler agentWebSocketHandler;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    private final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<String>> pendingExposeFutures =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Create a container request with integrated quota checking and scheduling
     * This creates a PENDING container, checks quota, schedules it, and assigns to device
     */
    @Transactional
    public Container createContainerRequest(Long userId, String image,
                                           Integer cpuCores, Long ramBytes, Long diskBytes,
                                           Long lifetimeMs) {
        return createContainerRequest(userId, image, cpuCores, ramBytes, diskBytes, lifetimeMs, null, null, null);
    }

    /**
     * Create a container request supporting optional exposed ports, environment variables, and startup command
     */
    @Transactional
    public Container createContainerRequest(Long userId, String image, 
                                           Integer cpuCores, Long ramBytes, Long diskBytes,
                                           Long lifetimeMs,
                                           List<Integer> ports,
                                           java.util.Map<String, String> environment,
                                           String command) {
        log.info("Creating container request for user ID: {}", userId);
        
        User user = userService.getUserById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        
        // STEP 1: Check user quota (using QuotaService)
        log.info("Checking quota for user {}", userId);
        quotaService.checkQuota(user, cpuCores, ramBytes);

        // Normalize requested ports
        List<Integer> cleanPorts = ports != null
            ? ports.stream().filter(p -> p != null && p >= 1 && p <= 65535).distinct().toList()
            : List.of();
        String portsCsv = cleanPorts.isEmpty()
            ? null
            : cleanPorts.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        String cleanCommand = (command != null && !command.isBlank()) ? command.trim() : null;
        
        // STEP 2: Create container entity (PENDING state)
        Container container = new Container();
        container.setContainerId(UUID.randomUUID().toString());
        container.setContainerName("container-" + userId + "-" + System.currentTimeMillis());
        container.setUser(user);
        container.setStatus(Container.ContainerStatus.PENDING);
        container.setImage(image);
        container.setAllocatedCpuCores(cpuCores);
        container.setAllocatedRamBytes(ramBytes);
        container.setAllocatedDiskBytes(diskBytes);
        container.setExposedPortsCsv(portsCsv);
        container.setCommand(cleanCommand);
        long safeLifetimeMs = (lifetimeMs != null && lifetimeMs > 0)
            ? Math.max(300_000L, Math.min(604_800_000L, lifetimeMs))
            : 14_400_000L;
        container.setExpiresAt(LocalDateTime.now().plus(
            java.time.Duration.ofMillis(safeLifetimeMs)
        ));
        
        container = containerRepository.save(container);
        log.info("Created container {} in PENDING state", container.getId());
        
        // STEP 3: Schedule container to a device
        try {
            com.campuscompute.dto.ContainerRequest request = new com.campuscompute.dto.ContainerRequest();
            request.setImage(image);
            request.setCpuCores(cpuCores);
            request.setRamBytes(ramBytes);
            request.setDiskBytes(diskBytes);
            request.setLifetimeMs(safeLifetimeMs);
            
            Long orgId = user.getOrganization() != null ? user.getOrganization().getId() : null;
            Device selectedDevice = schedulerService.selectBestDevice(request, orgId);
            log.info("Scheduler selected device {} for container {}", selectedDevice.getId(), container.getId());
            
            // STEP 4: Assign container to device
            container = assignContainerToDevice(container.getId(), selectedDevice.getId());
            
            // STEP 5: Send CREATE_CONTAINER message to agent via WebSocket
            try {
                sendCreateContainerToAgent(container, selectedDevice, cleanPorts, environment, cleanCommand);
            } catch (Exception e) {
                log.error("Failed to send CREATE_CONTAINER to agent: {}", e.getMessage());
                // Don't fail the request - agent might reconnect and pick up PENDING containers
            }
            
            return container;
            
        } catch (Exception e) {
            log.error("Failed to schedule/assign container {}: {}", container.getId(), e.getMessage());
            markContainerFailed(container.getId());
            throw e;
        }
    }
    
    /**
     * Send CREATE_CONTAINER message to agent via WebSocket
     */
    private void sendCreateContainerToAgent(Container container, Device device,
                                            List<Integer> ports,
                                            java.util.Map<String, String> environment,
                                            String command) {
        log.info("Sending CREATE_CONTAINER message to device {} for container {}", 
            device.getId(), container.getId());
        
        // Build container specification
        java.util.Map<String, Object> containerSpec = new java.util.HashMap<>();
        containerSpec.put("containerId", container.getId().toString());
        containerSpec.put("containerName", container.getContainerName());
        containerSpec.put("image", container.getImage());
        containerSpec.put("cpuCores", container.getAllocatedCpuCores());
        containerSpec.put("ramBytes", container.getAllocatedRamBytes());
        containerSpec.put("diskBytes", container.getAllocatedDiskBytes());
        if (ports != null && !ports.isEmpty()) {
            containerSpec.put("ports", ports);
        }
        if (environment != null && !environment.isEmpty()) {
            containerSpec.put("environment", environment);
        }
        if (command != null && !command.isBlank()) {
            containerSpec.put("command", command);
        }
        
        // Create message
        com.campuscompute.dto.AgentMessage message = 
            com.campuscompute.dto.AgentMessage.createContainer(
                device.getId(),
                container.getId().toString(),
                containerSpec
            );
        
        // Get agent session and send message
        webSocketSessionManager.getSession(device.getId()).ifPresentOrElse(
            session -> {
                try {
                    agentWebSocketHandler.sendMessage(session, message);
                    log.info("CREATE_CONTAINER message sent successfully to device {}", device.getId());
                } catch (Exception e) {
                    log.error("Failed to send message to agent: {}", e.getMessage());
                }
            },
            () -> log.error("No WebSocket session found for device {}", device.getId())
        );
    }
    
    /**
     * Send STOP_CONTAINER message to agent via WebSocket
     */
    private void sendStopContainerToAgent(Container container) {
        Device device = container.getDevice();
        log.info("Sending STOP_CONTAINER message to device {} for container {}", 
            device.getId(), container.getId());
        
        // Create message using factory method
        com.campuscompute.dto.AgentMessage message = 
            com.campuscompute.dto.AgentMessage.stopContainer(
                device.getId(),
                container.getId().toString(),
                container.getContainerId() // Docker container ID
            );
        
        // Send message
        webSocketSessionManager.getSession(device.getId()).ifPresentOrElse(
            session -> {
                try {
                    agentWebSocketHandler.sendMessage(session, message);
                    log.info("STOP_CONTAINER message sent successfully to device {}", device.getId());
                } catch (Exception e) {
                    log.error("Failed to send STOP_CONTAINER to agent: {}", e.getMessage());
                }
            },
            () -> log.error("No WebSocket session found for device {}", device.getId())
        );
    }
    
    /**
     * Send DELETE_CONTAINER message to agent via WebSocket
     */
    private void sendDeleteContainerToAgent(Container container) {
        Device device = container.getDevice();
        log.info("Sending DELETE_CONTAINER message to device {} for container {}", 
            device.getId(), container.getId());
        
        // Create message using factory method
        com.campuscompute.dto.AgentMessage message = 
            com.campuscompute.dto.AgentMessage.deleteContainer(
                device.getId(),
                container.getId().toString(),
                container.getContainerId() // Docker container ID
            );
        
        // Send message
        webSocketSessionManager.getSession(device.getId()).ifPresentOrElse(
            session -> {
                try {
                    agentWebSocketHandler.sendMessage(session, message);
                    log.info("DELETE_CONTAINER message sent successfully to device {}", device.getId());
                } catch (Exception e) {
                    log.error("Failed to send DELETE_CONTAINER to agent: {}", e.getMessage());
                }
            },
            () -> log.error("No WebSocket session found for device {}", device.getId())
        );
    }

    /**
     * Assign container to a device (after scheduling)
     */
    public Container assignContainerToDevice(Long containerId, Long deviceId) {
        log.info("Assigning container {} to device {}", containerId, deviceId);
        
        Container container = containerRepository.findById(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        Device device = deviceService.getDeviceById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        // Allocate resources on device
        deviceService.allocateResources(
            deviceId,
            container.getAllocatedCpuCores(),
            container.getAllocatedRamBytes(),
            container.getAllocatedDiskBytes()
        );
        
        container.setDevice(device);
        container.setStatus(Container.ContainerStatus.CREATING);
        
        return containerRepository.save(container);
    }

    /**
     * Mark container as running (after Docker creation)
     */
    public Container markContainerRunning(Long containerId, String dockerContainerId) {
        return markContainerRunning(containerId, dockerContainerId, null);
    }

    /**
     * Mark container as running and store published port mappings
     */
    public Container markContainerRunning(Long containerId, String dockerContainerId, java.util.Map<String, Object> portMappings) {
        log.info("Marking container {} as running", containerId);
        
        Container container = containerRepository.findById(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        container.setContainerId(dockerContainerId);
        container.setStatus(Container.ContainerStatus.RUNNING);
        container.setStartedAt(LocalDateTime.now());
        if (portMappings != null && !portMappings.isEmpty()) {
            try {
                container.setPortMappingsJson(objectMapper.writeValueAsString(portMappings));
            } catch (Exception e) {
                log.warn("Failed to serialize port mappings for container {}: {}", containerId, e.getMessage());
            }
        }
        
        return containerRepository.save(container);
    }

    public void updatePortMappings(Long containerId, java.util.Map<String, Object> portMappings) {
        if (portMappings == null || portMappings.isEmpty()) {
            return;
        }
        containerRepository.findById(containerId).ifPresent(container -> {
            try {
                container.setPortMappingsJson(objectMapper.writeValueAsString(portMappings));
                containerRepository.save(container);
            } catch (Exception e) {
                log.warn("Failed to update port mappings for container {}: {}", containerId, e.getMessage());
            }
        });
    }

    /**
     * Mark container as failed
     */
    public Container markContainerFailed(Long containerId) {
        log.error("Marking container {} as failed", containerId);
        
        Container container = containerRepository.findById(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        // Release resources if device was assigned
        if (container.getDevice() != null) {
            deviceService.releaseResources(
                container.getDevice().getId(),
                container.getAllocatedCpuCores(),
                container.getAllocatedRamBytes(),
                container.getAllocatedDiskBytes()
            );
        }
        
        container.setStatus(Container.ContainerStatus.FAILED);
        
        return containerRepository.save(container);
    }

    /**
     * Stop a running container
     */
    public Container stopContainer(Long containerId) {
        log.info("Stopping container ID: {}", containerId);
        
        Container container = containerRepository.findById(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        if (container.getStatus() != Container.ContainerStatus.RUNNING) {
            throw new IllegalStateException("Container is not running: " + containerId);
        }
        
        Device device = container.getDevice();
        boolean agentOnline = device != null
            && device.getStatus() == Device.DeviceStatus.ONLINE
            && webSocketSessionManager.getSession(device.getId()).isPresent();

        if (!agentOnline) {
            // Host device is offline - mark STOPPED immediately and release resources
            container.setStatus(Container.ContainerStatus.STOPPED);
            container.setStoppedAt(LocalDateTime.now());
            if (device != null) {
                deviceService.releaseResources(
                    device.getId(),
                    container.getAllocatedCpuCores(),
                    container.getAllocatedRamBytes(),
                    container.getAllocatedDiskBytes()
                );
            }
            containerRepository.save(container);
            return containerRepository.findByIdWithRelationships(containerId)
                .orElseThrow(() -> new IllegalArgumentException("Container not found after stop: " + containerId));
        }

        // Send STOP_CONTAINER message to agent
        if (container.getContainerId() != null) {
            try {
                sendStopContainerToAgent(container);
            } catch (Exception e) {
                log.error("Failed to send STOP_CONTAINER to agent: {}", e.getMessage());
                // Continue with database update even if WebSocket fails
            }
        }
        
        container.setStatus(Container.ContainerStatus.STOPPING);
        container.setStoppedAt(LocalDateTime.now());
        container.setServiceUrlsJson(null);
        
        // Don't release resources yet - wait for agent confirmation
        // Resources will be released when CONTAINER_STOPPED message arrives
        
        containerRepository.save(container);
        
        // Fetch with eager loading to avoid lazy initialization exception
        return containerRepository.findByIdWithRelationships(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found after stop: " + containerId));
    }

    /**
     * Restart a stopped container
     */
    public Container restartContainer(Long containerId) {
        log.info("Restarting container ID: {}", containerId);
        
        Container container = containerRepository.findByIdWithRelationships(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        if (container.getStatus() != Container.ContainerStatus.STOPPED) {
            throw new IllegalStateException("Container must be stopped to restart. Current status: " + container.getStatus());
        }
        
        if (container.getDevice() == null) {
            throw new IllegalStateException("Container has no assigned device");
        }

        if (container.getDevice().getStatus() != Device.DeviceStatus.ONLINE
                || webSocketSessionManager.getSession(container.getDevice().getId()).isEmpty()) {
            throw new IllegalStateException("Host device " + container.getDevice().getHostname() + " is currently OFFLINE");
        }

        long remainingMs = (container.getExpiresAt() != null && container.getExpiresAt().isAfter(LocalDateTime.now()))
                ? Math.max(300_000L, java.time.Duration.between(LocalDateTime.now(), container.getExpiresAt()).toMillis())
                : 14_400_000L;
        String labBlockReason = schedulerService.getLabBlockReasonForWindow(
                container.getDevice(), java.time.Instant.now(), remainingMs);
        if (labBlockReason != null) {
            throw new IllegalStateException("Cannot start container on " + container.getDevice().getHostname() + ": " + labBlockReason);
        }
        
        // Send RESTART_CONTAINER message to agent
        log.info("Sending RESTART_CONTAINER message to device {} for container {}", 
            container.getDevice().getId(), containerId);
        
        com.campuscompute.dto.AgentMessage message = 
            com.campuscompute.dto.AgentMessage.restartContainer(
                container.getDevice().getId(),
                container.getId().toString(),
                container.getContainerId()
            );
        
        webSocketSessionManager.getSession(container.getDevice().getId()).ifPresentOrElse(
            session -> {
                try {
                    agentWebSocketHandler.sendMessage(session, message);
                    log.info("RESTART_CONTAINER message sent successfully");
                } catch (Exception e) {
                    log.error("Failed to send RESTART_CONTAINER to agent: {}", e.getMessage());
                }
            },
            () -> log.error("No WebSocket session found for device {}", container.getDevice().getId())
        );
        
        // Reserve resources again
        deviceService.allocateResources(
            container.getDevice().getId(),
            container.getAllocatedCpuCores(),
            container.getAllocatedRamBytes(),
            container.getAllocatedDiskBytes()
        );
        
        // Update status to RESTARTING (will be confirmed by agent)
        container.setStatus(Container.ContainerStatus.RESTARTING);
        container.setStartedAt(LocalDateTime.now());
        container.setStoppedAt(null);
        
        containerRepository.save(container);
        
        // Fetch with eager loading to avoid lazy initialization exception
        return containerRepository.findByIdWithRelationships(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found after restart: " + containerId));
    }

    /**
     * Delete a container
     */
    public void deleteContainer(Long containerId) {
        log.info("Deleting container ID: {}", containerId);
        
        Container container = containerRepository.findById(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        
        // If already DELETED, just remove from database
        if (container.getStatus() == Container.ContainerStatus.DELETED) {
            log.info("Container {} already DELETED, removing from database", containerId);
            containerRepository.delete(container);
            return;
        }
        
        // Send DELETE_CONTAINER message to agent if container is running or stopped
        if (container.getDevice() != null && container.getContainerId() != null &&
            (container.getStatus() == Container.ContainerStatus.RUNNING || 
             container.getStatus() == Container.ContainerStatus.STOPPED)) {
            try {
                sendDeleteContainerToAgent(container);
            } catch (Exception e) {
                log.error("Failed to send DELETE_CONTAINER to agent: {}", e.getMessage());
                // Continue with database update even if WebSocket fails
            }
        }
        
        // Release resources if running
        if (container.getStatus() == Container.ContainerStatus.RUNNING) {
            if (container.getDevice() != null) {
                deviceService.releaseResources(
                    container.getDevice().getId(),
                    container.getAllocatedCpuCores(),
                    container.getAllocatedRamBytes(),
                    container.getAllocatedDiskBytes()
                );
            }
        }
        
        // Mark as DELETED (or remove from database if you prefer)
        container.setStatus(Container.ContainerStatus.DELETED);
        container.setServiceUrlsJson(null);
        containerRepository.save(container);
        log.info("Container {} marked as DELETED", containerId);
    }

    /**
     * Get container by ID with eager relationships
     */
    @Transactional(readOnly = true)
    public Optional<Container> getContainerByIdWithRelationships(Long id) {
        return containerRepository.findByIdWithRelationships(id);
    }

    /**
     * Expose a container TCP port publicly over HTTPS via cloudflared quick tunnel on the host agent.
     * Uses NOT_SUPPORTED propagation so no DB connection is held while waiting for the agent tunnel URL.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public String exposePort(Long containerId, int containerPort) {
        Container container = containerRepository.findByIdWithRelationships(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));

        if (container.getStatus() != Container.ContainerStatus.RUNNING || container.getDevice() == null) {
            throw new IllegalStateException("Container must be RUNNING on an online device to expose a port");
        }

        // Return already-active tunnel URL if cached on container
        if (container.getServiceUrlsJson() != null && !container.getServiceUrlsJson().isBlank()) {
            try {
                java.util.Map<?, ?> existing = objectMapper.readValue(container.getServiceUrlsJson(), java.util.Map.class);
                Object cachedUrl = existing.get(String.valueOf(containerPort));
                if (cachedUrl instanceof String s && s.startsWith("https://")) {
                    return s;
                }
            } catch (Exception ignored) {
            }
        }

        Long deviceId = container.getDevice().getId();
        var agentSession = webSocketSessionManager.getSession(deviceId)
            .orElseThrow(() -> new IllegalStateException("Host device " + container.getDevice().getHostname() + " is offline"));

        Integer hostPort = null;
        if (container.getPortMappingsJson() != null && !container.getPortMappingsJson().isBlank()) {
            try {
                java.util.Map<?, ?> map = objectMapper.readValue(container.getPortMappingsJson(), java.util.Map.class);
                Object val = map.get(String.valueOf(containerPort));
                if (val instanceof Number n) {
                    hostPort = n.intValue();
                }
            } catch (Exception ignored) {
            }
        }

        String requestId = containerId + ":" + containerPort + ":" + UUID.randomUUID().toString().substring(0, 8);
        java.util.concurrent.CompletableFuture<String> future = new java.util.concurrent.CompletableFuture<>();
        pendingExposeFutures.put(requestId, future);

        try {
            agentWebSocketHandler.sendMessage(
                agentSession,
                com.campuscompute.dto.AgentMessage.exposePort(deviceId, requestId, container.getContainerId(), containerPort, hostPort)
            );
            String tunnelUrl = future.get(55, java.util.concurrent.TimeUnit.SECONDS);
            saveServiceUrl(containerId, containerPort, tunnelUrl);
            return tunnelUrl;
        } catch (java.util.concurrent.TimeoutException te) {
            throw new IllegalStateException("Timed out waiting for agent to open tunnel for port " + containerPort);
        } catch (java.util.concurrent.ExecutionException ee) {
            String msg = ee.getCause() != null ? ee.getCause().getMessage() : ee.getMessage();
            throw new IllegalStateException("Failed to open tunnel: " + msg);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for tunnel");
        } finally {
            pendingExposeFutures.remove(requestId);
        }
    }

    public void completeExposePort(String requestId, String url, String error) {
        java.util.concurrent.CompletableFuture<String> future = pendingExposeFutures.remove(requestId);
        if (future != null) {
            if (error != null && !error.isBlank()) {
                future.completeExceptionally(new IllegalStateException(error));
            } else if (url != null && !url.isBlank()) {
                future.complete(url);
            } else {
                future.completeExceptionally(new IllegalStateException("Agent did not return a tunnel URL"));
            }
        }
    }

    @Transactional
    public void saveServiceUrl(Long containerId, int containerPort, String url) {
        containerRepository.findById(containerId).ifPresent(container -> {
            try {
                java.util.Map<String, String> urls = new java.util.HashMap<>();
                if (container.getServiceUrlsJson() != null && !container.getServiceUrlsJson().isBlank()) {
                    urls.putAll(objectMapper.readValue(container.getServiceUrlsJson(),
                        new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, String>>() {}));
                }
                if (url == null) {
                    urls.remove(String.valueOf(containerPort));
                } else {
                    urls.put(String.valueOf(containerPort), url);
                }
                container.setServiceUrlsJson(urls.isEmpty() ? null : objectMapper.writeValueAsString(urls));
                containerRepository.save(container);
            } catch (Exception e) {
                log.warn("Failed to persist service URL for container {}: {}", containerId, e.getMessage());
            }
        });
    }

    @Transactional
    public void closeExposedPort(Long containerId, int containerPort) {
        Container container = containerRepository.findByIdWithRelationships(containerId)
            .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        if (container.getDevice() != null && container.getContainerId() != null) {
            webSocketSessionManager.getSession(container.getDevice().getId()).ifPresent(session ->
                agentWebSocketHandler.sendMessage(session,
                    com.campuscompute.dto.AgentMessage.closePortTunnel(
                        container.getDevice().getId(), container.getContainerId(), containerPort
                    ))
            );
        }
        saveServiceUrl(containerId, containerPort, null);
    }

    /**
     * Get container by ID
     */
    public Optional<Container> getContainerById(Long id) {
        return containerRepository.findById(id);
    }

    /**
     * Get container by Docker container ID
     */
    public Optional<Container> getContainerByContainerId(String containerId) {
        return containerRepository.findByContainerId(containerId);
    }

    /**
     * Get all containers for a user
     */
    public List<Container> getContainersByUser(Long userId) {
        return containerRepository.findByUserIdWithDevice(userId);
    }

    /**
     * Get running containers for a user
     */
    public List<Container> getRunningContainersByUser(Long userId) {
        User user = userService.getUserById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        return containerRepository.findByUserAndStatus(user, Container.ContainerStatus.RUNNING);
    }

    /**
     * Get all containers on a device
     */
    public List<Container> getContainersByDevice(Long deviceId) {
        return containerRepository.findByDeviceId(deviceId);
    }

    /**
     * Get running containers on a device
     */
    public List<Container> getRunningContainersByDevice(Long deviceId) {
        Device device = deviceService.getDeviceById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        return containerRepository.findByDeviceAndStatus(device, Container.ContainerStatus.RUNNING);
    }

    /**
     * Get all containers by status
     */
    public List<Container> getContainersByStatus(Container.ContainerStatus status) {
        return containerRepository.findByStatus(status);
    }

    /**
     * Get all pending containers (need scheduling)
     */
    public List<Container> getPendingContainers() {
        return containerRepository.findByStatus(Container.ContainerStatus.PENDING);
    }

    /**
     * Scheduled check every 5 minutes to automatically stop expired containers and release resources.
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedRate = 300000)
    public void scheduledContainerExpirationCheck() {
        handleExpiredContainers();
    }

    /**
     * Find and handle expired containers
     */
    public List<Container> handleExpiredContainers() {
        LocalDateTime now = LocalDateTime.now();
        List<Container> expired = containerRepository.findExpiredContainers(now);

        if (!expired.isEmpty()) {
            log.info("Found {} expired container(s) to stop", expired.size());
        }

        for (Container container : expired) {
            try {
                log.info("Stopping expired container: {}", container.getId());
                stopContainer(container.getId());
            } catch (Exception e) {
                log.warn("Could not stop expired container {}: {}", container.getId(), e.getMessage());
            }
        }

        return expired;
    }

    /**
     * Shared ownership / organization-admin access check for REST & WebSocket handlers.
     */
    public boolean hasAccess(Container container, Long userId, String role, Long organizationId) {
        if (container == null) {
            return false;
        }
        if ("ROOT".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role)) {
            return true;
        }
        if (userId != null && container.getUser() != null && userId.equals(container.getUser().getId())) {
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
     * Get containers expiring soon (for notifications)
     */
    public List<Container> getContainersExpiringSoon(int minutesThreshold) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime threshold = now.plusMinutes(minutesThreshold);
        
        return containerRepository.findContainersExpiringSoon(now, threshold);
    }

    /**
     * Get user's current resource usage
     */
    public UserResourceUsage getUserResourceUsage(Long userId) {
        Long cpuCores = containerRepository.getTotalCpuCoresByUser(userId);
        Long ramBytes = containerRepository.getTotalRamBytesByUser(userId);
        long runningContainers = containerRepository.countByUserIdAndStatus(
            userId, Container.ContainerStatus.RUNNING
        );
        
        return new UserResourceUsage(
            cpuCores != null ? cpuCores : 0L,
            ramBytes != null ? ramBytes : 0L,
            runningContainers
        );
    }

    /**
     * Get cluster resource & duration availability combined with the student's remaining quota
     */
    @Transactional(readOnly = true)
    public java.util.Map<String, Object> getClusterAvailabilityForUser(Long userId) {
        User user = userService.getUserById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        Long orgId = user.getOrganization() != null ? user.getOrganization().getId() : null;

        java.util.Map<String, Object> availability = schedulerService.getClusterAvailability(orgId);
        QuotaService.QuotaInfo quota = quotaService.getRemainingQuota(user);

        java.util.Map<String, Object> quotaMap = new java.util.LinkedHashMap<>();
        quotaMap.put("maxContainers", user.getMaxContainers());
        quotaMap.put("usedContainers", quota.usedContainers());
        quotaMap.put("remainingContainers", quota.remainingContainers());
        quotaMap.put("maxCpuCores", user.getMaxCpuCores());
        quotaMap.put("usedCpuCores", quota.usedCpuCores());
        quotaMap.put("remainingCpuCores", quota.remainingCpuCores());
        quotaMap.put("maxRamGb", user.getMaxRamGb());
        quotaMap.put("usedRamGb", quota.usedRamGb());
        quotaMap.put("remainingRamGb", quota.remainingRamGb());

        availability.put("userQuota", quotaMap);
        return availability;
    }

    /**
     * Cleanup old stopped/deleted containers
     */
    public void cleanupOldContainers(int daysThreshold) {
        LocalDateTime threshold = LocalDateTime.now().minusDays(daysThreshold);
        containerRepository.deleteOldStoppedContainers(threshold);
        log.info("Cleaned up containers older than {} days", daysThreshold);
    }

    /**
     * User resource usage holder
     */
    public record UserResourceUsage(Long usedCpuCores, Long usedRamBytes, Long runningContainers) {}
}
