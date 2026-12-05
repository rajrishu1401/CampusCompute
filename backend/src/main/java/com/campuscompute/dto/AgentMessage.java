package com.campuscompute.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Message format for WebSocket communication between broker and agents
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AgentMessage {
    
    private MessageType type;
    private String requestId;  // Unique ID to track request-response pairs
    private Long deviceId;     // Device that sent/receives the message
    private LocalDateTime timestamp;
    private Map<String, Object> payload;
    private String error;      // Error message if any
    
    public enum MessageType {
        // Agent → Broker
        HEARTBEAT,              // Periodic health check with metrics
        DEVICE_REGISTERED,      // Device successfully enrolled
        CONTAINER_CREATED,      // Container successfully created
        CONTAINER_FAILED,       // Container creation failed
        CONTAINER_STOPPED,      // Container stopped
        CONTAINER_DELETED,      // Container deleted
        CONTAINER_RESTARTED,    // Container successfully restarted
        METRICS_UPDATE,         // Resource usage metrics
        TERMINAL_OUTPUT,        // Terminal output from container
        
        // Broker → Agent
        CREATE_CONTAINER,       // Request to create container
        STOP_CONTAINER,         // Request to stop container
        DELETE_CONTAINER,       // Request to delete container
        RESTART_CONTAINER,      // Request to restart container
        GET_CONTAINER_STATS,    // Request container statistics
        GET_CONTAINER_LOGS,     // Request container logs
        TERMINAL_ATTACH,        // Attach to container terminal
        TERMINAL_DETACH,        // Detach from container terminal
        TERMINAL_INPUT,         // Input to container terminal
        TERMINAL_RESIZE,        // Resize terminal dimensions
        STOP_AGENT,             // Request for agent to stop / deregister itself
        UPDATE_AGENT,           // Mandatory OTA update command for agent
        EXPOSE_PORT,            // Request agent to start cloudflared quick tunnel on a container port
        CLOSE_PORT_TUNNEL,      // Stop cloudflared quick tunnel for a container port
        PORT_EXPOSED,           // Agent reports exposed quick tunnel URL or error
        TUNNEL_OPEN,            // Open TCP-over-WebSocket stream to container port
        TUNNEL_OPENED,          // Agent acknowledges TCP stream open
        TUNNEL_DATA,            // Bidirectional base64 TCP payload
        TUNNEL_CLOSE,           // Close TCP stream
        
        // Bidirectional
        PING,                   // Keepalive ping
        PONG,                   // Keepalive pong response
        ERROR,                  // Error occurred
        ACK                     // Acknowledgment
    }
    
    /**
     * Create heartbeat message
     */
    public static AgentMessage heartbeat(Long deviceId, Map<String, Object> metrics) {
        return new AgentMessage(
            MessageType.HEARTBEAT,
            null,
            deviceId,
            LocalDateTime.now(),
            metrics,
            null
        );
    }
    
    /**
     * Create container creation request
     */
    public static AgentMessage createContainer(Long deviceId, String requestId, Map<String, Object> containerSpec) {
        return new AgentMessage(
            MessageType.CREATE_CONTAINER,
            requestId,
            deviceId,
            LocalDateTime.now(),
            containerSpec,
            null
        );
    }
    
    /**
     * Create container stop request
     */
    public static AgentMessage stopContainer(Long deviceId, String requestId, String containerId) {
        return new AgentMessage(
            MessageType.STOP_CONTAINER,
            requestId,
            deviceId,
            LocalDateTime.now(),
            Map.of("container_id", containerId),  // Use snake_case for Python agent
            null
        );
    }
    
    /**
     * Create container delete request
     */
    public static AgentMessage deleteContainer(Long deviceId, String requestId, String containerId) {
        return new AgentMessage(
            MessageType.DELETE_CONTAINER,
            requestId,
            deviceId,
            LocalDateTime.now(),
            Map.of("container_id", containerId),  // Use snake_case for Python agent
            null
        );
    }

    /**
     * Create container restart request
     */
    public static AgentMessage restartContainer(Long deviceId, String requestId, String containerId) {
        return new AgentMessage(
            MessageType.RESTART_CONTAINER,
            requestId,
            deviceId,
            LocalDateTime.now(),
            Map.of("container_id", containerId),
            null
        );
    }
    
    /**
     * Create error message
     */
    public static AgentMessage error(String requestId, String errorMessage) {
        return new AgentMessage(
            MessageType.ERROR,
            requestId,
            null,
            LocalDateTime.now(),
            null,
            errorMessage
        );
    }
    
    /**
     * Create ACK message
     */
    public static AgentMessage ack(String requestId) {
        return new AgentMessage(
            MessageType.ACK,
            requestId,
            null,
            LocalDateTime.now(),
            null,
            null
        );
    }

    /**
     * Create STOP_AGENT message
     */
    public static AgentMessage stopAgent(Long deviceId, String reason) {
        return new AgentMessage(
            MessageType.STOP_AGENT,
            null,
            deviceId,
            LocalDateTime.now(),
            Map.of("reason", reason != null ? reason : "Device deleted by administrator"),
            null
        );
    }

    /**
     * Create UPDATE_AGENT message for mandatory OTA self-update
     */
    public static AgentMessage updateAgent(Long deviceId, String version, String bundleUrl, boolean mandatory) {
        return new AgentMessage(
            MessageType.UPDATE_AGENT,
            null,
            deviceId,
            LocalDateTime.now(),
            Map.of(
                "version", version != null ? version : "1.1.0",
                "bundleUrl", bundleUrl != null ? bundleUrl : "",
                "mandatory", mandatory
            ),
            null
        );
    }

    public static AgentMessage exposePort(Long deviceId, String requestId, String containerId, int containerPort, Integer hostPort) {
        java.util.Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("container_id", containerId);
        payload.put("container_port", containerPort);
        if (hostPort != null) {
            payload.put("host_port", hostPort);
        }
        return new AgentMessage(MessageType.EXPOSE_PORT, requestId, deviceId, LocalDateTime.now(), payload, null);
    }

    public static AgentMessage closePortTunnel(Long deviceId, String containerId, int containerPort) {
        return new AgentMessage(
            MessageType.CLOSE_PORT_TUNNEL,
            null,
            deviceId,
            LocalDateTime.now(),
            Map.of("container_id", containerId, "container_port", containerPort),
            null
        );
    }

    public static AgentMessage tunnelOpen(Long deviceId, String tunnelId, String containerId, int containerPort, Integer hostPort) {
        java.util.Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("tunnel_id", tunnelId);
        payload.put("container_id", containerId);
        payload.put("container_port", containerPort);
        if (hostPort != null) {
            payload.put("host_port", hostPort);
        }
        return new AgentMessage(MessageType.TUNNEL_OPEN, tunnelId, deviceId, LocalDateTime.now(), payload, null);
    }

    public static AgentMessage tunnelData(Long deviceId, String tunnelId, String dataB64) {
        return new AgentMessage(
            MessageType.TUNNEL_DATA,
            tunnelId,
            deviceId,
            LocalDateTime.now(),
            Map.of("tunnel_id", tunnelId, "data", dataB64),
            null
        );
    }

    public static AgentMessage tunnelClose(Long deviceId, String tunnelId) {
        return new AgentMessage(
            MessageType.TUNNEL_CLOSE,
            tunnelId,
            deviceId,
            LocalDateTime.now(),
            Map.of("tunnel_id", tunnelId),
            null
        );
    }
}
