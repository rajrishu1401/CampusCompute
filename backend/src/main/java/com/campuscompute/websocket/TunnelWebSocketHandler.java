package com.campuscompute.websocket;

import com.campuscompute.dto.AgentMessage;
import com.campuscompute.entity.Container;
import com.campuscompute.security.JwtUtil;
import com.campuscompute.service.ContainerService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Raw TCP-over-WebSocket tunnel endpoint:
 * /ws/tunnel/{containerId}/{containerPort}?token=<JWT>
 *
 * Bridges client binary WebSocket frames bidirectionally to any published TCP port
 * inside a running container on an enrolled CampusCompute agent.
 */
@Component
@Slf4j
public class TunnelWebSocketHandler extends AbstractWebSocketHandler {

    private final ContainerService containerService;
    private final WebSocketSessionManager sessionManager;
    private final AgentWebSocketHandler agentWebSocketHandler;
    private final JwtUtil jwtUtil;
    private final ObjectMapper objectMapper;

    private final Map<String, WebSocketSession> clientSessions = new ConcurrentHashMap<>();
    private final Map<String, Long> tunnelDeviceMap = new ConcurrentHashMap<>();

    public TunnelWebSocketHandler(
        @Lazy ContainerService containerService,
        WebSocketSessionManager sessionManager,
        @Lazy AgentWebSocketHandler agentWebSocketHandler,
        JwtUtil jwtUtil,
        ObjectMapper objectMapper
    ) {
        this.containerService = containerService;
        this.sessionManager = sessionManager;
        this.agentWebSocketHandler = agentWebSocketHandler;
        this.jwtUtil = jwtUtil;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String path = session.getUri() != null ? session.getUri().getPath() : "";
        String query = session.getUri() != null ? session.getUri().getQuery() : "";
        String[] parts = path.split("/");
        // Expected: "", "ws", "tunnel", "{containerId}", "{port}"
        if (parts.length < 5) {
            session.close(CloseStatus.BAD_DATA.withReason("Expected /ws/tunnel/{containerId}/{port}"));
            return;
        }

        Long containerId;
        int containerPort;
        try {
            containerId = Long.parseLong(parts[3]);
            containerPort = Integer.parseInt(parts[4]);
            if (containerPort < 1 || containerPort > 65535) {
                throw new IllegalArgumentException("Port out of range");
            }
        } catch (Exception e) {
            session.close(CloseStatus.BAD_DATA.withReason("Invalid containerId or port"));
            return;
        }

        // Authenticate via JWT query parameter (?token=...)
        String token = extractQueryParam(query, "token");
        if (token == null || token.isBlank() || !jwtUtil.validateToken(token)) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Valid JWT token required"));
            return;
        }

        Long userId = jwtUtil.extractUserId(token);
        String role = jwtUtil.extractRole(token);
        Long orgId = jwtUtil.extractOrganizationId(token);

        Container container = containerService.getContainerByIdWithRelationships(containerId).orElse(null);
        if (container == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Container not found"));
            return;
        }

        if (!hasPermission(container, userId, role, orgId)) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Access denied for container"));
            return;
        }

        if (container.getStatus() != Container.ContainerStatus.RUNNING || container.getDevice() == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Container is not running"));
            return;
        }

        Long deviceId = container.getDevice().getId();
        WebSocketSession agentSession = sessionManager.getSession(deviceId).orElse(null);
        if (agentSession == null || !agentSession.isOpen()) {
            session.close(CloseStatus.SERVER_ERROR.withReason("Host agent is offline"));
            return;
        }

        Integer hostPort = resolveHostPort(container, containerPort);
        String tunnelId = session.getId();
        clientSessions.put(tunnelId, session);
        tunnelDeviceMap.put(tunnelId, deviceId);

        agentWebSocketHandler.sendMessage(
            agentSession,
            AgentMessage.tunnelOpen(deviceId, tunnelId, container.getContainerId(), containerPort, hostPort)
        );
        log.info("Opened TCP tunnel {} -> container {} port {} (hostPort={}) on device {}",
            tunnelId, containerId, containerPort, hostPort, deviceId);
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) throws Exception {
        ByteBuffer buf = message.getPayload();
        byte[] bytes = new byte[buf.remaining()];
        buf.get(bytes);
        forwardClientBytes(session.getId(), bytes);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        byte[] bytes = message.getPayload().getBytes(StandardCharsets.UTF_8);
        forwardClientBytes(session.getId(), bytes);
    }

    private void forwardClientBytes(String tunnelId, byte[] bytes) {
        Long deviceId = tunnelDeviceMap.get(tunnelId);
        if (deviceId == null) {
            return;
        }
        sessionManager.getSession(deviceId).ifPresent(agentSession -> {
            String b64 = Base64.getEncoder().encodeToString(bytes);
            agentWebSocketHandler.sendMessage(agentSession, AgentMessage.tunnelData(deviceId, tunnelId, b64));
        });
    }

    public void sendAgentTunnelData(String tunnelId, String b64Data) {
        WebSocketSession client = clientSessions.get(tunnelId);
        if (client == null || !client.isOpen()) {
            return;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(b64Data);
            synchronized (client) {
                client.sendMessage(new BinaryMessage(decoded));
            }
        } catch (Exception e) {
            log.warn("Error writing tunnel {} to client: {}", tunnelId, e.getMessage());
            closeTunnel(tunnelId, "Client write error");
        }
    }

    public void closeFromAgent(String tunnelId, String reason) {
        WebSocketSession client = clientSessions.remove(tunnelId);
        tunnelDeviceMap.remove(tunnelId);
        if (client != null && client.isOpen()) {
            try {
                client.close(CloseStatus.NORMAL.withReason(reason != null ? reason : "Remote tunnel closed"));
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        closeTunnel(session.getId(), status.getReason());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        closeTunnel(session.getId(), exception.getMessage());
    }

    private void closeTunnel(String tunnelId, String reason) {
        clientSessions.remove(tunnelId);
        Long deviceId = tunnelDeviceMap.remove(tunnelId);
        if (deviceId != null) {
            sessionManager.getSession(deviceId).ifPresent(agentSession ->
                agentWebSocketHandler.sendMessage(agentSession, AgentMessage.tunnelClose(deviceId, tunnelId))
            );
            log.info("Closed TCP tunnel {} ({})", tunnelId, reason != null ? reason : "client disconnected");
        }
    }

    private Integer resolveHostPort(Container container, int containerPort) {
        if (container.getPortMappingsJson() == null || container.getPortMappingsJson().isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(container.getPortMappingsJson());
            JsonNode mapped = node.get(String.valueOf(containerPort));
            if (mapped != null && mapped.isInt()) {
                return mapped.asInt();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private boolean hasPermission(Container container, Long userId, String role, Long orgId) {
        if ("ROOT".equalsIgnoreCase(role) || "ADMIN".equalsIgnoreCase(role)) {
            return true;
        }
        if (container.getUser() != null && container.getUser().getId().equals(userId)) {
            return true;
        }
        if ("ORG_ADMIN".equalsIgnoreCase(role) && orgId != null) {
            if (container.getUser() != null && container.getUser().getOrganization() != null) {
                return orgId.equals(container.getUser().getOrganization().getId());
            }
        }
        return false;
    }

    private String extractQueryParam(String query, String key) {
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0 && pair.substring(0, idx).equals(key)) {
                return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
