package com.campuscompute.service;

import com.campuscompute.dto.ContainerRequest;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.Reservation;
import com.campuscompute.entity.User;
import com.campuscompute.exception.NoDeviceAvailableException;
import com.campuscompute.repository.ContainerRepository;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.LabRepository;
import com.campuscompute.repository.OrganizationRepository;
import com.campuscompute.repository.ReservationRepository;
import com.campuscompute.repository.UserRepository;
import com.campuscompute.scheduler.AdaptiveSchedulerStrategy;
import com.campuscompute.scheduler.FirstAvailableStrategy;
import com.campuscompute.websocket.WebSocketSessionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.WebSocketSession;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LabAndFacultyManagementTest {

    @Mock private ReservationRepository reservationRepository;
    @Mock private ContainerRepository containerRepository;
    @Mock private LabRepository labRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private DeviceRepository deviceRepository;
    @Mock private UserRepository userRepository;
    @Mock private QuotaService quotaService;
    @Mock private UserService userService;

    @InjectMocks private ReservationService reservationService;
    @InjectMocks private LabService labService;

    @Test
    void isLabBlockedAt_handlesOneTimeAndRecurringWindows() {
        LocalDateTime mondayTenAm = LocalDateTime.of(2026, 12, 7, 10, 30); // Monday -> dayOfWeek=1

        Reservation oneTime = new Reservation();
        oneTime.setRecurring(false);
        oneTime.setStartTime(LocalDateTime.of(2026, 12, 7, 10, 0));
        oneTime.setEndTime(LocalDateTime.of(2026, 12, 7, 12, 0));

        Reservation weeklyTuesday = new Reservation();
        weeklyTuesday.setRecurring(true);
        weeklyTuesday.setDayOfWeek(2); // Tuesday
        weeklyTuesday.setStartTime(LocalDateTime.of(2026, 12, 1, 9, 0));
        weeklyTuesday.setEndTime(LocalDateTime.of(2026, 12, 1, 11, 0));

        when(reservationRepository.findByLabId(5L)).thenReturn(List.of(weeklyTuesday, oneTime));

        assertTrue(reservationService.isLabBlockedAt(5L, mondayTenAm));
        assertFalse(reservationService.isLabBlockedAt(5L, LocalDateTime.of(2026, 12, 7, 12, 15)));
        assertTrue(reservationService.isLabBlockedAt(5L, LocalDateTime.of(2026, 12, 8, 9, 30))); // Tuesday recurring
    }

    @Test
    void isLabBlockedAtInstant_respectsReservationTimezoneOnUtcServer() {
        Reservation istBooking = new Reservation();
        istBooking.setRecurring(false);
        istBooking.setStartTime(LocalDateTime.of(2026, 12, 6, 18, 0));
        istBooking.setEndTime(LocalDateTime.of(2026, 12, 6, 19, 0));
        istBooking.setTimeZone("Asia/Kolkata");

        when(reservationRepository.findByLabId(8L)).thenReturn(List.of(istBooking));

        // 12:35 UTC == 18:05 IST -> MUST be blocked
        assertTrue(reservationService.isLabBlockedAtInstant(8L, Instant.parse("2026-12-06T12:35:00Z")));
        // 12:15 UTC == 17:45 IST -> NOT blocked yet
        assertFalse(reservationService.isLabBlockedAtInstant(8L, Instant.parse("2026-12-06T12:15:00Z")));
        // 13:35 UTC == 19:05 IST -> ENDED, NOT blocked
        assertFalse(reservationService.isLabBlockedAtInstant(8L, Instant.parse("2026-12-06T13:35:00Z")));
    }

    @Test
    void deleteLab_detachesAssignedDevicesWithoutError() {
        Lab lab = new Lab();
        lab.setId(7L);
        lab.setName("Networks Lab");

        Device d1 = new Device();
        d1.setId(11L);
        d1.setHostname("pc-1");
        d1.setLab(lab);
        d1.setLabName("Networks Lab");
        d1.setStatus(Device.DeviceStatus.ONLINE);

        when(labRepository.findById(7L)).thenReturn(Optional.of(lab));
        when(deviceRepository.findByLabId(7L)).thenReturn(List.of(d1));

        labService.deleteLab(7L);

        assertNull(d1.getLab());
        assertEquals("Unassigned", d1.getLabName());
        verify(deviceRepository).save(d1);
        verify(labRepository).delete(lab);
    }

    @Test
    void assignFacultyToLab_validatesRoleAndOrganization() {
        Organization org = new Organization();
        org.setId(1L);

        Lab lab = new Lab();
        lab.setId(9L);
        lab.setName("Compiler Lab");
        lab.setOrganization(org);

        User faculty = new User();
        faculty.setId(50L);
        faculty.setUsername("fac50");
        faculty.setRole(User.UserRole.FACULTY);
        faculty.setOrganization(org);

        when(labRepository.findById(9L)).thenReturn(Optional.of(lab));
        when(userRepository.findById(50L)).thenReturn(Optional.of(faculty));
        when(labRepository.save(any(Lab.class))).thenAnswer(inv -> inv.getArgument(0));

        Lab updated = labService.assignFacultyToLab(9L, 50L, 1L);
        assertEquals(faculty, updated.getFaculty());

        Lab unassigned = labService.assignFacultyToLab(9L, null, 1L);
        assertNull(unassigned.getFaculty());
        verify(reservationRepository, never()).delete(any());
        verify(reservationRepository, never()).deleteAll(any());
    }

    @Test
    void schedulerService_excludesClosedLabDeviceAndAllowsUnassignedPoolDevice() {
        FirstAvailableStrategy firstAvailable = new FirstAvailableStrategy();
        AdaptiveSchedulerStrategy adaptive = mock(AdaptiveSchedulerStrategy.class);
        WebSocketSessionManager sessionManager = mock(WebSocketSessionManager.class);
        SchedulerService scheduler = new SchedulerService(
                deviceRepository, reservationService, adaptive, firstAvailable, sessionManager
        );
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "strategyName", "first-available");

        Organization org = new Organization();
        org.setId(1L);

        Lab closedLab = new Lab();
        closedLab.setId(2L);
        closedLab.setName("SOCS LAB 2");
        closedLab.setIsActive(true);
        closedLab.setFaculty(null);

        Device laptop = new Device();
        laptop.setId(10L);
        laptop.setHostname("LAPTOP-IQ7I38PQ");
        laptop.setEnabled(true);
        laptop.setStatus(Device.DeviceStatus.ONLINE);
        laptop.setOrganization(org);
        laptop.setLab(closedLab);
        laptop.setTotalCpuCores(8);
        laptop.setUsedCpuCores(0);
        laptop.setTotalRamBytes(16L * 1024 * 1024 * 1024);
        laptop.setUsedRamBytes(0L);
        laptop.setTotalDiskBytes(200L * 1024 * 1024 * 1024);
        laptop.setUsedDiskBytes(0L);

        Device tsk = new Device();
        tsk.setId(20L);
        tsk.setHostname("TSK");
        tsk.setEnabled(true);
        tsk.setStatus(Device.DeviceStatus.ONLINE);
        tsk.setOrganization(org);
        tsk.setLab(null);
        tsk.setTotalCpuCores(4);
        tsk.setUsedCpuCores(0);
        tsk.setTotalRamBytes(8L * 1024 * 1024 * 1024);
        tsk.setUsedRamBytes(0L);
        tsk.setTotalDiskBytes(100L * 1024 * 1024 * 1024);
        tsk.setUsedDiskBytes(0L);

        WebSocketSession wsSession = mock(WebSocketSession.class);
        when(sessionManager.getSession(10L)).thenReturn(Optional.of(wsSession));
        when(sessionManager.getSession(20L)).thenReturn(Optional.of(wsSession));

        ContainerRequest req = new ContainerRequest();
        req.setImage("ubuntu:latest");
        req.setCpuCores(1);
        req.setRamBytes(1024L * 1024 * 1024);
        req.setDiskBytes(10L * 1024 * 1024 * 1024);

        // With both LAPTOP (closed lab) and TSK (unassigned), only TSK may be selected
        when(deviceRepository.findOnlineDevicesWithLabDetails()).thenReturn(List.of(laptop, tsk));
        Device selected = scheduler.selectBestDevice(req, 1L);
        assertEquals(20L, selected.getId());
        assertNotNull(scheduler.getLabBlockReason(laptop, LocalDateTime.now()));
        assertNull(scheduler.getLabBlockReason(tsk, LocalDateTime.now()));

        // When only closed-lab LAPTOP is online, allocation must throw NoDeviceAvailableException with clear reason
        when(deviceRepository.findOnlineDevicesWithLabDetails()).thenReturn(List.of(laptop));
        NoDeviceAvailableException closedEx =
                assertThrows(NoDeviceAvailableException.class, () -> scheduler.selectBestDevice(req, 1L));
        assertTrue(closedEx.getMessage().contains("no assigned faculty"));
    }

    @Test
    void schedulerService_rejectsWhenUpcomingLabScheduleShortensWindowAndDiagnosesReason() {
        FirstAvailableStrategy firstAvailable = new FirstAvailableStrategy();
        AdaptiveSchedulerStrategy adaptive = mock(AdaptiveSchedulerStrategy.class);
        WebSocketSessionManager sessionManager = mock(WebSocketSessionManager.class);
        SchedulerService scheduler = new SchedulerService(
                deviceRepository, reservationService, adaptive, firstAvailable, sessionManager
        );
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "strategyName", "first-available");

        Organization org = new Organization();
        org.setId(1L);

        User faculty = new User();
        faculty.setId(5L);

        Lab socsLab = new Lab();
        socsLab.setId(100L);
        socsLab.setName("SOCS LAB");
        socsLab.setIsActive(true);
        socsLab.setFaculty(faculty);

        Device labPc = new Device();
        labPc.setId(11L);
        labPc.setHostname("LAB-PC-1");
        labPc.setEnabled(true);
        labPc.setStatus(Device.DeviceStatus.ONLINE);
        labPc.setOrganization(org);
        labPc.setLab(socsLab);
        labPc.setTotalCpuCores(8);
        labPc.setUsedCpuCores(0);
        labPc.setTotalRamBytes(16L * 1024 * 1024 * 1024);
        labPc.setUsedRamBytes(0L);
        labPc.setTotalDiskBytes(200L * 1024 * 1024 * 1024);
        labPc.setUsedDiskBytes(0L);

        WebSocketSession wsSession = mock(WebSocketSession.class);
        when(sessionManager.getSession(11L)).thenReturn(Optional.of(wsSession));
        when(deviceRepository.findOnlineDevicesWithLabDetails()).thenReturn(List.of(labPc));

        // Upcoming class in 45 min
        Reservation upcoming = new Reservation();
        upcoming.setRecurring(false);
        upcoming.setDescription("DBMS Practical");
        upcoming.setTimeZone("Asia/Kolkata");
        LocalDateTime nowIst = LocalDateTime.now(java.time.ZoneId.of("Asia/Kolkata"));
        upcoming.setStartTime(nowIst.plusMinutes(45));
        upcoming.setEndTime(nowIst.plusMinutes(105));
        when(reservationRepository.findByLabId(100L)).thenReturn(List.of(upcoming));

        // 1) Requesting 2 hours must FAIL with schedule-conflict diagnostic
        ContainerRequest twoHours = new ContainerRequest();
        twoHours.setImage("ubuntu:latest");
        twoHours.setCpuCores(2);
        twoHours.setRamBytes(2L * 1024 * 1024 * 1024);
        twoHours.setDiskBytes(10L * 1024 * 1024 * 1024);
        twoHours.setLifetimeMs(2L * 60 * 60 * 1000);

        NoDeviceAvailableException schedEx =
                assertThrows(NoDeviceAvailableException.class, () -> scheduler.selectBestDevice(twoHours, 1L));
        assertTrue(schedEx.getMessage().contains("schedule"));
        assertTrue(schedEx.getMessage().contains("DBMS Practical"));

        // 2) Requesting 30 minutes (fits before 45-min class) succeeds on LAB-PC-1
        twoHours.setLifetimeMs(30L * 60 * 1000);
        assertEquals(11L, scheduler.selectBestDevice(twoHours, 1L).getId());

        // 3) Requesting 30 minutes with 32 cores fails with hardware-capacity diagnostic
        ContainerRequest hugeReq = new ContainerRequest();
        hugeReq.setImage("ubuntu:latest");
        hugeReq.setCpuCores(32);
        hugeReq.setRamBytes(64L * 1024 * 1024 * 1024);
        hugeReq.setDiskBytes(10L * 1024 * 1024 * 1024);
        hugeReq.setLifetimeMs(30L * 60 * 1000);

        NoDeviceAvailableException capEx =
                assertThrows(NoDeviceAvailableException.class, () -> scheduler.selectBestDevice(hugeReq, 1L));
        assertTrue(capEx.getMessage().contains("exceed currently available capacity"));
        assertTrue(capEx.getMessage().contains("LAB-PC-1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void availabilityService_buildsTimelineAndFindsEarliestFeasibleWindowAfterClassBooking() {
        WebSocketSessionManager sessionManager = mock(WebSocketSessionManager.class);
        AvailabilityService availabilityService = new AvailabilityService(
                deviceRepository, containerRepository, reservationService, quotaService, userService, sessionManager
        );

        Organization org = new Organization();
        org.setId(1L);

        User student = new User();
        student.setId(77L);
        student.setOrganization(org);
        student.setMaxContainers(3);
        student.setMaxCpuCores(4);
        student.setMaxRamGb(8);
        when(userService.getUserById(77L)).thenReturn(Optional.of(student));
        when(quotaService.getRemainingQuota(student)).thenReturn(new QuotaService.QuotaInfo(3, 4, 8, 0, 0, 0));

        User faculty = new User();
        faculty.setId(5L);
        faculty.setFullName("Krishna Bisht");

        Lab socsLab = new Lab();
        socsLab.setId(100L);
        socsLab.setName("SOCS LAB");
        socsLab.setIsActive(true);
        socsLab.setFaculty(faculty);

        Device labPc = new Device();
        labPc.setId(11L);
        labPc.setHostname("LAPTOP-IQ7I38PQ");
        labPc.setEnabled(true);
        labPc.setStatus(Device.DeviceStatus.ONLINE);
        labPc.setOrganization(org);
        labPc.setLab(socsLab);
        labPc.setTotalCpuCores(8);
        labPc.setUsedCpuCores(0);
        labPc.setTotalRamBytes(16L * 1024 * 1024 * 1024);
        labPc.setUsedRamBytes(0L);
        labPc.setTotalDiskBytes(200L * 1024 * 1024 * 1024);
        labPc.setUsedDiskBytes(0L);

        WebSocketSession wsSession = mock(WebSocketSession.class);
        when(sessionManager.getSession(11L)).thenReturn(Optional.of(wsSession));
        when(deviceRepository.findByOrganizationIdWithLabDetails(1L)).thenReturn(List.of(labPc));
        when(containerRepository.findByDeviceIdAndStatusIn(eq(11L), any())).thenReturn(List.of());

        // Fixed Instant: 2026-12-06T12:50:00Z == 18:20 IST, while class booking runs 18:00 - 19:00 IST
        Instant fixedNow = Instant.parse("2026-12-06T12:50:00Z");
        Reservation activeBooking = new Reservation();
        activeBooking.setRecurring(false);
        activeBooking.setDescription("Placement OA");
        activeBooking.setLabName("SOCS LAB");
        activeBooking.setTimeZone("Asia/Kolkata");
        activeBooking.setStartTime(LocalDateTime.of(2026, 12, 6, 18, 0));
        activeBooking.setEndTime(LocalDateTime.of(2026, 12, 6, 19, 0));
        when(reservationRepository.findByLabId(100L)).thenReturn(List.of(activeBooking));

        // 1) Overview shows 0 free now AND earliest future opening in ~40m (19:00 IST)
        java.util.Map<String, Object> avail = availabilityService.getClusterAvailabilityForUser(77L, fixedNow);
        java.util.Map<String, Object> summary = (java.util.Map<String, Object>) avail.get("summary");
        assertEquals(0, summary.get("freeNowNodes"));
        assertEquals(1, summary.get("bookedNowNodes"));
        java.util.Map<String, Object> earliest = (java.util.Map<String, Object>) summary.get("earliestFutureAvailable");
        assertNotNull(earliest);
        assertEquals("LAPTOP-IQ7I38PQ", earliest.get("hostname"));
        assertEquals(40L, ((Number) earliest.get("minutesUntilOpen")).longValue());

        // 2) Feasibility finder returns AVAILABLE_LATER for 4 cores / 8 GB / 3h starting right after class
        java.util.Map<String, Object> check = availabilityService.findFeasibleSlots(
                77L, 4, 8.0, 20L, 3L * 60 * 60 * 1000, fixedNow);
        assertEquals("AVAILABLE_LATER", check.get("status"));
        assertEquals(false, check.get("availableNow"));
        List<java.util.Map<String, Object>> matches = (List<java.util.Map<String, Object>>) check.get("matchingSlots");
        assertEquals(1, matches.size());
        assertEquals(40L, ((Number) matches.get(0).get("minutesUntilStart")).longValue());

        // 3) Requesting 32 cores / 64 GB returns HARDWARE_EXCEEDED
        java.util.Map<String, Object> tooBig = availabilityService.findFeasibleSlots(
                77L, 32, 64.0, 20L, 60L * 60 * 1000, fixedNow);
        assertEquals("HARDWARE_EXCEEDED", tooBig.get("status"));
    }
}
