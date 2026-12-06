package com.campuscompute.security;

import com.campuscompute.controller.AuthController;
import com.campuscompute.dto.ApiResponse;
import com.campuscompute.dto.LoginRequest;
import com.campuscompute.dto.LoginResponse;
import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.User;
import com.campuscompute.repository.ContainerRepository;
import com.campuscompute.service.ContainerService;
import com.campuscompute.service.DeviceService;
import com.campuscompute.service.QuotaService;
import com.campuscompute.service.SchedulerService;
import com.campuscompute.service.UserService;
import com.campuscompute.websocket.AgentWebSocketHandler;
import com.campuscompute.websocket.TerminalWebSocketHandler;
import com.campuscompute.websocket.WebSocketSessionManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthRateLimiterAndAccessTest {

    @Mock private UserService userService;
    @Mock private JwtUtil jwtUtil;
    @Mock private ContainerRepository containerRepository;
    @Mock private DeviceService deviceService;
    @Mock private QuotaService quotaService;
    @Mock private SchedulerService schedulerService;
    @Mock private WebSocketSessionManager webSocketSessionManager;
    @Mock private AgentWebSocketHandler agentWebSocketHandler;

    @Test
    void loginRateLimiter_blocksSixthAttemptWithinWindow() {
        AuthController controller = new AuthController(userService, jwtUtil);
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-Forwarded-For")).thenReturn("203.0.113.10");

        LoginRequest badCreds = new LoginRequest();
        badCreds.setUsername("victim");
        badCreds.setPassword("wrong");

        when(userService.authenticateUser("victim", "wrong")).thenReturn(Optional.empty());

        for (int i = 0; i < 5; i++) {
            ResponseEntity<ApiResponse<LoginResponse>> resp = controller.login(badCreds, req);
            assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        }

        ResponseEntity<ApiResponse<LoginResponse>> blocked = controller.login(badCreds, req);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, blocked.getStatusCode());
    }

    @Test
    void containerHasAccess_enforcesOwnerAndOrgBoundaries() {
        ContainerService service = new ContainerService(
                containerRepository, deviceService, userService, quotaService,
                schedulerService, webSocketSessionManager, agentWebSocketHandler, new ObjectMapper()
        );

        Organization org1 = new Organization();
        org1.setId(100L);

        User owner = new User();
        owner.setId(5L);
        owner.setOrganization(org1);

        User labFaculty = new User();
        labFaculty.setId(77L);

        Lab lab = new Lab();
        lab.setId(10L);
        lab.setFaculty(labFaculty);

        Device dev = new Device();
        dev.setOrganization(org1);
        dev.setLab(lab);

        Container container = new Container();
        container.setId(9L);
        container.setUser(owner);
        container.setDevice(dev);

        assertTrue(service.hasAccess(container, 5L, "STUDENT", 100L));
        assertFalse(service.hasAccess(container, 6L, "STUDENT", 100L));
        assertTrue(service.hasAccess(container, 99L, "ORG_ADMIN", 100L));
        assertFalse(service.hasAccess(container, 99L, "ORG_ADMIN", 200L));
        assertTrue(service.hasAccess(container, 77L, "FACULTY", 100L));
        assertFalse(service.hasAccess(container, 88L, "FACULTY", 100L));
        assertTrue(service.hasAccess(container, 1L, "ROOT", null));
    }

    @Test
    void terminalWebSocket_rejectsMissingTokenBeforeContainerLookup() throws Exception {
        ContainerService containerService = mock(ContainerService.class);
        TerminalWebSocketHandler handler = new TerminalWebSocketHandler(
                containerService, webSocketSessionManager, agentWebSocketHandler, new ObjectMapper(), jwtUtil
        );

        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getUri()).thenReturn(URI.create("ws://localhost:8080/ws/terminal/9"));
        when(session.getId()).thenReturn("ws-1");

        handler.afterConnectionEstablished(session);

        verify(session).close(argThat(status -> status.getCode() == CloseStatus.POLICY_VIOLATION.getCode()));
        verifyNoInteractions(containerService);
    }
}
