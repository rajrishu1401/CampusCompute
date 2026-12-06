package com.campuscompute.websocket;

import com.campuscompute.dto.AgentMessage;
import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.service.DeviceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * Handles WebSocket connections from agents
 * Processes heartbeats, container lifecycle events, and metrics
 */
@Component
@Slf4j
public class AgentWebSocketHandler extends TextWebSocketHandler {
    
    private final WebSocketSessionManager sessionManager;
    private final DeviceService deviceService;
    private final ObjectMapper objectMapper;
    
    // Lazy injection to avoid circular dependency
    @Autowired
    @Lazy
    private com.campuscompute.service.ContainerService containerService;
    
    @Autowired
    private com.campuscompute.repository.ContainerRepository containerRepository;
    
    @Autowired
    @Lazy
    private TerminalWebSocketHandler terminalWebSocketHandler;

    @Autowired
    @Lazy
    private TunnelWebSocketHandler tunnelWebSocketHandler;

    @org.springframework.beans.factory.annotation.Value("${app.agent-latest-version:1.1.0}")
    private String agentLatestVersion;

    @org.springframework.beans.factory.annotation.Value("${app.agent-bundle-url:https://github.com/rajrishu1401/CampusCompute/archive/refs/heads/main.zip}")
    private String agentBundleUrl;
    
    public AgentWebSocketHandler(WebSocketSessionManager sessionManager,
                                 DeviceService deviceService,
                                 ObjectMapper objectMapper) {
        this.sessionManager = sessionManager;
        this.deviceService = deviceService;
        this.objectMapper = objectMapper;
    }
    
    @Override
    @Transactional
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        log.info("New WebSocket connection established: {}", session.getId());
        
        // Extract device ID and enrollment token from query params
        // Format: ws://broker:8081/ws/agent?deviceId=123&enrollmentToken=xxx&organizationId=1
        String query = session.getUri().getQuery();
        Long deviceId = extractDeviceId(query);
        String enrollmentToken = extractEnrollmentToken(query);
        String deviceSecret = extractParam(query, "deviceSecret");
        boolean supportsSecret = "1".equals(extractParam(query, "supportsSecret"));
        Long organizationId = extractOrganizationId(query);
        boolean newlyEnrolledOrMigrated = false;
        
        // If enrollment token is provided, exchange one-time 10-min token for permanent deviceSecret
        if (enrollmentToken != null && !enrollmentToken.isEmpty()) {
            log.info("Enrollment token provided, attempting device registration");
            
            try {
                // Register device with enrollment token
                Device device = deviceService.registerDeviceWithToken(enrollmentToken, query);
                deviceId = device.getId();
                organizationId = device.getOrganization() != null ? device.getOrganization().getId() : null;
                newlyEnrolledOrMigrated = true;
                
                log.info("✅ Device registered successfully: {} (ID: {}, Org: {})", 
                    device.getHostname(), deviceId, organizationId);
                
            } catch (Exception e) {
                log.error("Failed to register device with token: {}", e.getMessage());
                session.close(CloseStatus.POLICY_VIOLATION.withReason("Invalid enrollment token: " + e.getMessage()));
                return;
            }
        }
        
        if (deviceId == null) {
            log.error("No deviceId provided or device not registered, closing connection");
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Device not found or not registered"));
            return;
        }
        
        // Verify device exists
        Device device = deviceService.getDeviceById(deviceId).orElse(null);
        if (device == null) {
            log.error("Device {} not found, closing connection", deviceId);
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Device not found or removed"));
            return;
        }

        // Authenticate returning devices via permanent deviceSecret (skip if just enrolled via token)
        if (!newlyEnrolledOrMigrated) {
            String storedSecret = device.getDeviceSecret();
            if (storedSecret != null && !storedSecret.isBlank()) {
                if (deviceSecret == null || !storedSecret.equals(deviceSecret)) {
                    log.error("Invalid or missing deviceSecret for device {}", deviceId);
                    session.close(CloseStatus.POLICY_VIOLATION.withReason("Invalid or revoked device credentials"));
                    return;
                }
            } else if (supportsSecret) {
                // Pre-Option-B active device migrating automatically once agent supports deviceSecret persistence
                deviceService.ensureDeviceSecret(deviceId);
                device = deviceService.getDeviceById(deviceId).orElse(device);
                newlyEnrolledOrMigrated = true;
            }
        }
        
        // Verify organization context if provided
        if (organizationId != null && device.getOrganization() != null) {
            if (!organizationId.equals(device.getOrganization().getId())) {
                log.error("Organization ID mismatch for device {}: expected {}, got {}", 
                    deviceId, device.getOrganization().getId(), organizationId);
                session.close(CloseStatus.BAD_DATA.withReason("Organization mismatch"));
                return;
            }
        }
        
        // Register session
        sessionManager.registerSession(deviceId, session);
        
        // Update device status to ONLINE
        deviceService.updateDeviceStatus(deviceId, Device.DeviceStatus.ONLINE);
        deviceService.updateLastHeartbeat(deviceId);
        
        log.info("✅ Agent connected for device {}: {} (Org: {})", 
            deviceId, device.getHostname(), 
            device.getOrganization() != null ? device.getOrganization().getCode() : "NONE");
        
        // Send ACK with device info (including numeric device ID, deviceSecret when issued, and latest agent version)
        AgentMessage ack = AgentMessage.ack(null);
        java.util.Map<String, Object> ackPayload = new java.util.HashMap<>();
        ackPayload.put("deviceId", deviceId);
        ackPayload.put("latestAgentVersion", agentLatestVersion);
        ackPayload.put("agentBundleUrl", agentBundleUrl);
        ackPayload.put("mandatoryUpdate", true);
        if (newlyEnrolledOrMigrated && device.getDeviceSecret() != null) {
            ackPayload.put("deviceSecret", device.getDeviceSecret());
        }
        ack.setPayload(ackPayload);
        sendMessage(session, ack);
    }
    
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String payload = message.getPayload();
        log.debug("Received message: {}", payload);
        
        try {
            AgentMessage agentMessage = objectMapper.readValue(payload, AgentMessage.class);
            handleAgentMessage(session, agentMessage);
        } catch (Exception e) {
            log.error("Error parsing message: {}", e.getMessage(), e);
            AgentMessage error = AgentMessage.error(null, "Invalid message format: " + e.getMessage());
            sendMessage(session, error);
        }
    }
    
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        log.info("WebSocket connection closed: {} ({})", session.getId(), status);
        
        Long deviceId = sessionManager.getDeviceId(session).orElse(null);
        boolean removedActive = sessionManager.removeSession(session);
        
        if (deviceId != null && removedActive) {
            // Update device status to OFFLINE only if this was the active session
            deviceService.updateDeviceStatus(deviceId, Device.DeviceStatus.OFFLINE);
            log.info("Device {} marked as OFFLINE", deviceId);
        }
    }
    
    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        log.error("WebSocket transport error: {}", exception.getMessage(), exception);
        
        Long deviceId = sessionManager.getDeviceId(session).orElse(null);
        sessionManager.removeSession(session);
        // Do not immediately flip device OFFLINE / containers STOPPED on disconnect;
        // checkStaleDevices() enforces the 90s heartbeat grace period so OTA restarts
        // and brief network drops never disturb running containers.
        if (deviceId != null) {
            log.info("Agent WebSocket disconnected for device {} (grace window active via heartbeat timeout)", deviceId);
        }
    }
    
    /**
     * Handle incoming message from agent
     */
    private void handleAgentMessage(WebSocketSession session, AgentMessage message) {
        Long deviceId = message.getDeviceId();
        
        log.debug("Processing {} message from device {}", message.getType(), deviceId);
        
        switch (message.getType()) {
            case HEARTBEAT -> handleHeartbeat(session, deviceId, message.getPayload());
            case CONTAINER_CREATED -> handleContainerCreated(message);
            case CONTAINER_FAILED -> handleContainerFailed(message);
            case CONTAINER_STOPPED -> handleContainerStopped(message);
            case CONTAINER_DELETED -> handleContainerDeleted(message);
            case CONTAINER_RESTARTED -> handleContainerRestarted(message);
            case METRICS_UPDATE -> handleMetricsUpdate(deviceId, message.getPayload());
            case TERMINAL_OUTPUT -> handleTerminalOutput(message);
            case PORT_EXPOSED -> handlePortExposed(message);
            case TUNNEL_OPENED -> log.debug("Agent opened TCP tunnel {}", message.getRequestId());
            case TUNNEL_DATA -> handleTunnelData(message);
            case TUNNEL_CLOSE -> handleTunnelClose(message);
            case PONG -> log.debug("Received PONG from device {}", deviceId);
            case ERROR -> log.error("Agent error: {}", message.getError());
            default -> log.warn("Unknown message type: {}", message.getType());
        }
    }
    
    /**
     * Handle heartbeat from agent and push mandatory OTA update if version is outdated
     */
    private void handleHeartbeat(WebSocketSession session, Long deviceId, Map<String, Object> metrics) {
        log.debug("Heartbeat from device {}", deviceId);
        
        // Update last heartbeat timestamp
        deviceService.updateLastHeartbeat(deviceId);
        
        // Update device metrics if provided
        if (metrics != null && !metrics.isEmpty()) {
            updateDeviceMetrics(deviceId, metrics);

            Object runningObj = metrics.get("running_containers");
            if (runningObj instanceof java.util.List<?> rawList) {
                @SuppressWarnings("unchecked")
                java.util.List<java.util.Map<String, Object>> runningList = (java.util.List<java.util.Map<String, Object>>) rawList;
                deviceService.syncRunningContainers(deviceId, runningList, objectMapper);
            }

            Object versionObj = metrics.get("agent_version");
            String reportedVersion = versionObj != null ? versionObj.toString().trim() : null;
            if (isVersionOlder(reportedVersion, agentLatestVersion)) {
                Object alreadySent = session.getAttributes().get("updateCommandSentFor");
                if (!agentLatestVersion.equals(alreadySent)) {
                    log.info("Device {} running outdated agent v{} (latest v{}). Pushing mandatory UPDATE_AGENT...",
                        deviceId, reportedVersion != null ? reportedVersion : "unknown", agentLatestVersion);
                    session.getAttributes().put("updateCommandSentFor", agentLatestVersion);
                    sendMessage(session, AgentMessage.updateAgent(deviceId, agentLatestVersion, agentBundleUrl, true));
                }
            }
        }
    }

    private boolean isVersionOlder(String current, String latest) {
        if (latest == null || latest.isBlank()) {
            return false;
        }
        if (current == null || current.isBlank()) {
            return true;
        }
        try {
            String[] currParts = current.replaceFirst("^v", "").split("\\.");
            String[] latestParts = latest.replaceFirst("^v", "").split("\\.");
            int maxLen = Math.max(currParts.length, latestParts.length);
            for (int i = 0; i < maxLen; i++) {
                int c = i < currParts.length ? Integer.parseInt(currParts[i].replaceAll("[^0-9]", "")) : 0;
                int l = i < latestParts.length ? Integer.parseInt(latestParts[i].replaceAll("[^0-9]", "")) : 0;
                if (c < l) return true;
                if (c > l) return false;
            }
            return false;
        } catch (Exception e) {
            return !current.trim().equals(latest.trim());
        }
    }
    
    /**
     * Handle container created notification
     */
    private void handleContainerCreated(AgentMessage message) {
        String requestId = message.getRequestId();
        Map<String, Object> payload = message.getPayload();
        
        log.info("Container created - requestId: {}, payload: {}", requestId, payload);
        
        try {
            // Extract container info
            Long containerId = Long.parseLong(requestId);
            String dockerContainerId = (String) payload.get("container_id");
            @SuppressWarnings("unchecked")
            Map<String, Object> portMappings = payload.get("port_mappings") instanceof Map
                ? (Map<String, Object>) payload.get("port_mappings")
                : null;
            
            // Update container status in database
            if (containerService != null) {
                containerService.markContainerRunning(containerId, dockerContainerId, portMappings);
                log.info("Container {} marked as RUNNING in database (ports={})", containerId, portMappings);
            } else {
                log.warn("ContainerService not available, cannot update container status");
            }
        } catch (Exception e) {
            log.error("Error handling container created: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Handle container creation failure
     */
    private void handleContainerFailed(AgentMessage message) {
        String requestId = message.getRequestId();
        String error = message.getError();
        
        log.error("Container creation failed - requestId: {}, error: {}", requestId, error);
        
        try {
            // Update container status to FAILED
            Long containerId = Long.parseLong(requestId);
            
            if (containerService != null) {
                containerService.markContainerFailed(containerId);
                log.info("Container {} marked as FAILED in database", containerId);
            } else {
                log.warn("ContainerService not available, cannot update container status");
            }
        } catch (Exception e) {
            log.error("Error handling container failed: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Handle container stopped notification
     */
    private void handleContainerStopped(AgentMessage message) {
        String requestId = message.getRequestId();
        log.info("Container stopped - requestId: {}", requestId);
        
        try {
            Long containerId = Long.parseLong(requestId);
            
            // Agent confirms container is stopped - just update database
            // Don't call stopContainer() as it would send another WebSocket message
            if (containerService != null) {
                containerService.getContainerById(containerId).ifPresent(container -> {
                    if (container.getStatus() != Container.ContainerStatus.STOPPED) {
                        container.setStatus(Container.ContainerStatus.STOPPED);
                        container.setStoppedAt(java.time.LocalDateTime.now());
                        
                        // Release resources
                        if (container.getDevice() != null) {
                            try {
                                deviceService.releaseResources(
                                    container.getDevice().getId(),
                                    container.getAllocatedCpuCores(),
                                    container.getAllocatedRamBytes(),
                                    container.getAllocatedDiskBytes()
                                );
                            } catch (Exception e) {
                                log.error("Error releasing resources: {}", e.getMessage());
                            }
                        }
                        
                        // Save directly to repository
                        containerRepository.save(container);
                        log.info("Container {} marked as STOPPED in database", containerId);
                    }
                });
            }
        } catch (Exception e) {
            log.error("Error handling container stopped: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Handle container deleted notification
     */
    private void handleContainerDeleted(AgentMessage message) {
        String requestId = message.getRequestId();
        log.info("Container deleted - requestId: {}", requestId);
        
        try {
            Long containerId = Long.parseLong(requestId);
            
            // Agent confirms container is deleted - just update database
            // Don't call deleteContainer() as it would send another WebSocket message
            if (containerService != null) {
                containerService.getContainerById(containerId).ifPresent(container -> {
                    if (container.getStatus() != Container.ContainerStatus.DELETED) {
                        // Release resources if not already released
                        if (container.getStatus() == Container.ContainerStatus.RUNNING && container.getDevice() != null) {
                            try {
                                deviceService.releaseResources(
                                    container.getDevice().getId(),
                                    container.getAllocatedCpuCores(),
                                    container.getAllocatedRamBytes(),
                                    container.getAllocatedDiskBytes()
                                );
                            } catch (Exception e) {
                                log.error("Error releasing resources: {}", e.getMessage());
                            }
                        }
                        
                        container.setStatus(Container.ContainerStatus.DELETED);
                        
                        // Save directly to repository
                        containerRepository.save(container);
                        log.info("Container {} marked as DELETED in database", containerId);
                    }
                });
            }
        } catch (Exception e) {
            log.error("Error handling container deleted: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Handle container restarted notification
     */
    private void handleContainerRestarted(AgentMessage message) {
        String requestId = message.getRequestId();
        Map<String, Object> payload = message.getPayload();
        
        log.info("Container restarted - requestId: {}, payload: {}", requestId, payload);
        
        try {
            Long containerId = Long.parseLong(requestId);
            
            // Agent confirms container is restarted and running
            if (containerService != null) {
                containerService.getContainerById(containerId).ifPresent(container -> {
                    if (container.getStatus() != Container.ContainerStatus.RUNNING) {
                        container.setStatus(Container.ContainerStatus.RUNNING);
                        container.setStartedAt(java.time.LocalDateTime.now());
                        container.setStoppedAt(null);
                        container.setServiceUrlsJson(null);
                        
                        // Save directly to repository
                        containerRepository.save(container);
                        log.info("Container {} marked as RUNNING after restart", containerId);
                    }
                    if (payload != null && payload.get("port_mappings") instanceof Map<?, ?> rawMap) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> pm = (Map<String, Object>) rawMap;
                        containerService.updatePortMappings(containerId, pm);
                    }
                });
            }
        } catch (Exception e) {
            log.error("Error handling container restarted: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Handle metrics update
     */
    private void handleMetricsUpdate(Long deviceId, Map<String, Object> metrics) {
        log.debug("Metrics update from device {}: {}", deviceId, metrics);
        updateDeviceMetrics(deviceId, metrics);
    }
    
    /**
     * Update device metrics
     */
    private void updateDeviceMetrics(Long deviceId, Map<String, Object> metrics) {
        try {
            // Support both flat HEARTBEAT keys and nested METRICS_UPDATE keys
            Double cpuPercent = getDoubleValue(metrics, "cpu_percent");
            Double ramPercent = getDoubleValue(metrics, "ram_percent");
            Integer totalCpuCores = getIntegerValue(metrics, "total_cpu_cores");
            Long totalRamBytes = getLongValue(metrics, "total_ram_bytes");
            Long totalDiskBytes = getLongValue(metrics, "total_disk_bytes");

            if (metrics.get("cpu") instanceof Map<?, ?> cpuMap) {
                if (totalCpuCores == null) totalCpuCores = getIntegerValue(cpuMap, "total_cores");
                if (cpuPercent == null) cpuPercent = getDoubleValue(cpuMap, "current_load_percent");
            }
            if (metrics.get("memory") instanceof Map<?, ?> memMap) {
                if (totalRamBytes == null) totalRamBytes = getLongValue(memMap, "total_bytes");
                if (ramPercent == null) ramPercent = getDoubleValue(memMap, "used_percent");
            }
            if (metrics.get("disk") instanceof Map<?, ?> diskMap) {
                if (totalDiskBytes == null) totalDiskBytes = getLongValue(diskMap, "total_bytes");
            }

            Object ipObj = metrics.get("ip_address");
            if (ipObj instanceof String ipStr && !ipStr.isBlank()) {
                deviceService.updateDeviceIp(deviceId, ipStr);
            }

            String agentVersion = metrics.get("agent_version") != null ? metrics.get("agent_version").toString() : null;
            String dockerVersion = metrics.get("docker_version") != null ? metrics.get("docker_version").toString() : null;

            deviceService.updateDeviceTelemetry(
                deviceId,
                totalCpuCores,
                totalRamBytes,
                totalDiskBytes,
                cpuPercent,
                ramPercent,
                agentVersion,
                dockerVersion
            );
        } catch (Exception e) {
            log.error("Error updating device metrics: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Send message to agent
     */
    public void sendMessage(WebSocketSession session, AgentMessage message) {
        try {
            String json = objectMapper.writeValueAsString(message);
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            }
            log.debug("Sent message: {}", message.getType());
        } catch (Exception e) {
            log.error("Error sending message: {}", e.getMessage(), e);
        }
    }
    
    /**
     * Extract device ID from query string (supports both numeric and string device IDs)
     */
    private Long extractDeviceId(String query) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        
        // Parse deviceId=123 or deviceId=LAPTOP-ABC
        String[] params = query.split("&");
        for (String param : params) {
            String[] keyValue = param.split("=");
            if (keyValue.length == 2 && "deviceId".equals(keyValue[0])) {
                try {
                    // Try parsing as Long first
                    return Long.parseLong(keyValue[1]);
                } catch (NumberFormatException e) {
                    // If it's not a number, it's a string device ID - look it up in database
                    log.info("String device ID provided: {}, looking up in database", keyValue[1]);
                    Optional<Device> device = deviceService.getDeviceByDeviceId(keyValue[1]);
                    if (device.isPresent()) {
                        log.info("Found device with ID: {}", device.get().getId());
                        return device.get().getId();
                    } else {
                        log.warn("Device with deviceId {} not found in database", keyValue[1]);
                        return null;
                    }
                }
            }
        }
        
        return null;
    }
    
    private String extractParam(String query, String paramName) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        String[] params = query.split("&");
        for (String param : params) {
            int eqIdx = param.indexOf('=');
            if (eqIdx > 0 && paramName.equals(param.substring(0, eqIdx))) {
                return param.substring(eqIdx + 1);
            }
        }
        return null;
    }

    /**
     * Extract enrollment token from query string
     */
    private String extractEnrollmentToken(String query) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        
        // Parse enrollmentToken=xxx
        String[] params = query.split("&");
        for (String param : params) {
            String[] keyValue = param.split("=");
            if (keyValue.length == 2 && "enrollmentToken".equals(keyValue[0])) {
                return keyValue[1];
            }
        }
        
        return null;
    }
    
    /**
     * Extract organization ID from query string
     */
    private Long extractOrganizationId(String query) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        
        // Parse organizationId=1
        String[] params = query.split("&");
        for (String param : params) {
            String[] keyValue = param.split("=");
            if (keyValue.length == 2 && "organizationId".equals(keyValue[0])) {
                try {
                    return Long.parseLong(keyValue[1]);
                } catch (NumberFormatException e) {
                    log.error("Invalid organizationId format: {}", keyValue[1]);
                }
            }
        }
        
        return null;
    }
    
    // Helper methods to extract values from metrics map
    
    private Double getDoubleValue(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        return null;
    }
    
    private Long getLongValue(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return null;
    }
    
    private Integer getIntegerValue(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return null;
    }
    
    /**
     * Handle terminal output from agent
     */
    private void handleTerminalOutput(AgentMessage message) {
        String terminalSessionId = (String) message.getPayload().get("terminal_session_id");
        String output = (String) message.getPayload().get("output");
        
        if (terminalSessionId != null && output != null && terminalWebSocketHandler != null) {
            terminalWebSocketHandler.sendTerminalOutput(terminalSessionId, output);
        }
    }

    private void handlePortExposed(AgentMessage message) {
        Map<String, Object> payload = message.getPayload();
        String requestId = message.getRequestId();
        if (containerService != null && requestId != null) {
            String url = payload != null && payload.get("url") != null ? payload.get("url").toString() : null;
            String err = message.getError();
            if (err == null && payload != null && payload.get("error") != null) {
                err = payload.get("error").toString();
            }
            containerService.completeExposePort(requestId, url, err);
        }
    }

    private void handleTunnelData(AgentMessage message) {
        Map<String, Object> payload = message.getPayload();
        if (payload == null || tunnelWebSocketHandler == null) {
            return;
        }
        Object tunnelIdObj = payload.get("tunnel_id");
        Object dataObj = payload.get("data");
        if (tunnelIdObj != null && dataObj != null) {
            tunnelWebSocketHandler.sendAgentTunnelData(tunnelIdObj.toString(), dataObj.toString());
        }
    }

    private void handleTunnelClose(AgentMessage message) {
        Map<String, Object> payload = message.getPayload();
        String tunnelId = message.getRequestId();
        if (tunnelId == null && payload != null && payload.get("tunnel_id") != null) {
            tunnelId = payload.get("tunnel_id").toString();
        }
        String reason = payload != null && payload.get("reason") != null ? payload.get("reason").toString() : message.getError();
        if (tunnelId != null && tunnelWebSocketHandler != null) {
            tunnelWebSocketHandler.closeFromAgent(tunnelId, reason);
        }
    }
}
