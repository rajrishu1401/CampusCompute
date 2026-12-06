package com.campuscompute.service;

import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.Reservation;
import com.campuscompute.entity.User;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.LabRepository;
import com.campuscompute.repository.OrganizationRepository;
import com.campuscompute.repository.ReservationRepository;
import com.campuscompute.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LabAndFacultyManagementTest {

    @Mock private ReservationRepository reservationRepository;
    @Mock private LabRepository labRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private DeviceRepository deviceRepository;
    @Mock private UserRepository userRepository;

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
}
