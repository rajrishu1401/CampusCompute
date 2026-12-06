package com.campuscompute.scheduler;

import com.campuscompute.dto.ContainerRequest;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Reservation;
import com.campuscompute.entity.User;
import com.campuscompute.service.ReservationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdaptiveSchedulerStrategyTest {

    private static final long GB = 1024L * 1024L * 1024L;

    @Mock
    private ReservationService reservationService;

    @InjectMocks
    private AdaptiveSchedulerStrategy strategy;

    @BeforeEach
    void setUpWeights() {
        ReflectionTestUtils.setField(strategy, "cpuWeight", 0.30);
        ReflectionTestUtils.setField(strategy, "ramWeight", 0.30);
        ReflectionTestUtils.setField(strategy, "loadWeight", 0.20);
        ReflectionTestUtils.setField(strategy, "reservationWeight", 0.15);
        ReflectionTestUtils.setField(strategy, "reliabilityWeight", 0.05);
    }

    private Device makeDevice(Long id, String hostname, int totalCpu, int usedCpu, long totalRamGb, long usedRamGb, double cpuLoad) {
        Device d = new Device();
        d.setId(id);
        d.setHostname(hostname);
        d.setDeviceId("dev-" + id);
        d.setLabName("General Lab");
        d.setStatus(Device.DeviceStatus.ONLINE);
        d.setTotalCpuCores(totalCpu);
        d.setUsedCpuCores(usedCpu);
        d.setTotalRamBytes(totalRamGb * GB);
        d.setUsedRamBytes(usedRamGb * GB);
        d.setTotalDiskBytes(100L * GB);
        d.setUsedDiskBytes(10L * GB);
        d.setCpuLoadPercent(cpuLoad);
        d.setRamLoadPercent(20.0);
        return d;
    }

    private ContainerRequest makeRequest(int cpu, long ramGb, long diskGb) {
        ContainerRequest req = new ContainerRequest();
        req.setImage("ubuntu:latest");
        req.setCpuCores(cpu);
        req.setRamBytes(ramGb * GB);
        req.setDiskBytes(diskGb * GB);
        return req;
    }

    @Test
    void selectDevice_returnsNullWhenListEmptyOrInsufficientResources() {
        ContainerRequest req = makeRequest(4, 8, 10);
        assertNull(strategy.selectDevice(List.of(), req));

        Device smallNode = makeDevice(1L, "small-pc", 2, 0, 4, 0, 10.0);
        assertNull(strategy.selectDevice(List.of(smallNode), req));
    }

    @Test
    void selectDevice_favorsHigherAvailableResourcesAndLowerLoad() {
        Device busyNode = makeDevice(1L, "busy-pc", 8, 6, 16, 12, 75.0);
        Device idleNode = makeDevice(2L, "idle-pc", 8, 1, 16, 2, 10.0);

        Device selected = strategy.selectDevice(List.of(busyNode, idleNode), makeRequest(2, 2, 10));
        assertNotNull(selected);
        assertEquals(2L, selected.getId());
    }

    @Test
    void selectDevice_penalizesDeviceWithUpcomingLabReservation() {
        User faculty = new User();
        faculty.setId(99L);

        Lab reservedLab = new Lab();
        reservedLab.setId(10L);
        reservedLab.setName("CS Lab 1");
        reservedLab.setIsActive(true);
        reservedLab.setFaculty(faculty);

        Lab freeLab = new Lab();
        freeLab.setId(20L);
        freeLab.setName("Open Lab");
        freeLab.setIsActive(true);
        freeLab.setFaculty(faculty);

        Device reservedNode = makeDevice(1L, "reserved-pc", 8, 2, 16, 4, 20.0);
        reservedNode.setLab(reservedLab);
        reservedNode.setLabName(reservedLab.getName());

        Device freeNode = makeDevice(2L, "free-pc", 8, 2, 16, 4, 20.0);
        freeNode.setLab(freeLab);
        freeNode.setLabName(freeLab.getName());

        Reservation imminentClass = new Reservation();
        imminentClass.setStartTime(LocalDateTime.now().plusMinutes(20));
        imminentClass.setEndTime(LocalDateTime.now().plusMinutes(80));

        when(reservationService.getNextReservation(eq(10L), any(LocalDateTime.class)))
                .thenReturn(imminentClass);
        when(reservationService.getNextReservation(eq(20L), any(LocalDateTime.class)))
                .thenReturn(null);

        ContainerRequest req = makeRequest(2, 2, 10);
        double reservedScore = strategy.calculateDeviceScore(reservedNode, req);
        double freeScore = strategy.calculateDeviceScore(freeNode, req);

        assertTrue(freeScore > reservedScore, "Free node score should exceed node with imminent reservation");
        assertEquals(2L, strategy.selectDevice(List.of(reservedNode, freeNode), req).getId());
    }

    @Test
    void selectDevice_excludesDeviceInActiveLabReservation() {
        User faculty = new User();
        faculty.setId(99L);

        Lab busyLab = new Lab();
        busyLab.setId(30L);
        busyLab.setName("OS Lab");
        busyLab.setIsActive(true);
        busyLab.setFaculty(faculty);

        Device labPc = makeDevice(1L, "lab-pc", 16, 0, 32, 0, 5.0);
        labPc.setLab(busyLab);
        labPc.setLabName(busyLab.getName());

        Device unassignedPc = makeDevice(2L, "pool-pc", 4, 0, 8, 0, 20.0);

        when(reservationService.isLabBlockedAt(eq(30L), any(LocalDateTime.class))).thenReturn(true);

        ContainerRequest req = makeRequest(2, 4, 10);
        // Only the lab device fails hard block when alone
        assertNull(strategy.selectDevice(List.of(labPc), req));
        // Unassigned device outside any blocked lab is selected instead
        Device selected = strategy.selectDevice(List.of(labPc, unassignedPc), req);
        assertNotNull(selected);
        assertEquals(2L, selected.getId());
    }

    @Test
    void selectDevice_excludesDeviceInLabWithoutFaculty() {
        Lab closedLab = new Lab();
        closedLab.setId(40L);
        closedLab.setName("Unassigned Faculty Lab");
        closedLab.setIsActive(true);
        closedLab.setFaculty(null); // No faculty -> closed permanently until reassigned

        Device labPc = makeDevice(1L, "closed-lab-pc", 16, 0, 32, 0, 5.0);
        labPc.setLab(closedLab);
        labPc.setLabName(closedLab.getName());

        ContainerRequest req = makeRequest(2, 4, 10);
        assertNull(strategy.selectDevice(List.of(labPc), req));
    }
}
