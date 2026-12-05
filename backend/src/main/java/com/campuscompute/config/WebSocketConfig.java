package com.campuscompute.config;

import com.campuscompute.websocket.AgentWebSocketHandler;
import com.campuscompute.websocket.TerminalWebSocketHandler;
import com.campuscompute.websocket.TunnelWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * WebSocket configuration for agent communication, terminal access, and TCP tunnels
 * Endpoints:
 * - /ws/agent - For agent connections (heartbeat, container events)
 * - /ws/terminal/{containerId} - For terminal sessions
 * - /ws/tunnel/{containerId}/{port} - For raw TCP tunnels to container ports
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {
    
    private final AgentWebSocketHandler agentWebSocketHandler;
    private final TerminalWebSocketHandler terminalWebSocketHandler;
    private final TunnelWebSocketHandler tunnelWebSocketHandler;
    
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Agent WebSocket endpoint (plain WebSocket for Python agents)
        registry.addHandler(agentWebSocketHandler, "/ws/agent")
                .setAllowedOrigins("*");
        
        // Terminal WebSocket endpoint (for user terminal access)
        registry.addHandler(terminalWebSocketHandler, "/ws/terminal/**")
                .setAllowedOrigins("*");

        // Raw TCP tunnel WebSocket endpoint (for accessing any container port from anywhere)
        registry.addHandler(tunnelWebSocketHandler, "/ws/tunnel/**")
                .setAllowedOrigins("*");
    }

    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(2 * 1024 * 1024);
        container.setMaxBinaryMessageBufferSize(2 * 1024 * 1024);
        return container;
    }
}
