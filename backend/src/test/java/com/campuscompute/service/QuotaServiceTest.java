package com.campuscompute.service;

import com.campuscompute.entity.Container;
import com.campuscompute.entity.User;
import com.campuscompute.exception.QuotaExceededException;
import com.campuscompute.repository.ContainerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaServiceTest {

    private static final long GB = 1024L * 1024L * 1024L;

    @Mock
    private ContainerRepository containerRepository;

    @InjectMocks
    private QuotaService quotaService;

    private User student;

    @BeforeEach
    void setUp() {
        student = new User();
        student.setId(42L);
        student.setUsername("student1");
        student.setMaxContainers(3);
        student.setMaxCpuCores(4);
        student.setMaxRamGb(8);
    }

    @Test
    void checkQuota_passesWhenWithinLimits() {
        when(containerRepository.countByUserIdAndStatus(42L, Container.ContainerStatus.RUNNING)).thenReturn(1L);
        when(containerRepository.getTotalCpuCoresByUser(42L)).thenReturn(2L);
        when(containerRepository.getTotalRamBytesByUser(42L)).thenReturn(4L * GB);

        assertDoesNotThrow(() -> quotaService.checkQuota(student, 2, 4L * GB));
    }

    @Test
    void checkQuota_throwsWhenMaxContainersReached() {
        when(containerRepository.countByUserIdAndStatus(42L, Container.ContainerStatus.RUNNING)).thenReturn(3L);

        assertThrows(QuotaExceededException.class, () -> quotaService.checkQuota(student, 1, 1L * GB));
    }

    @Test
    void checkQuota_throwsWhenCpuExceeded() {
        when(containerRepository.countByUserIdAndStatus(42L, Container.ContainerStatus.RUNNING)).thenReturn(1L);
        when(containerRepository.getTotalCpuCoresByUser(42L)).thenReturn(3L);

        assertThrows(QuotaExceededException.class, () -> quotaService.checkQuota(student, 2, 1L * GB));
    }

    @Test
    void checkQuota_throwsWhenRamExceeded() {
        when(containerRepository.countByUserIdAndStatus(42L, Container.ContainerStatus.RUNNING)).thenReturn(1L);
        when(containerRepository.getTotalCpuCoresByUser(42L)).thenReturn(1L);
        when(containerRepository.getTotalRamBytesByUser(42L)).thenReturn(6L * GB);

        assertThrows(QuotaExceededException.class, () -> quotaService.checkQuota(student, 1, 4L * GB));
    }

    @Test
    void getRemainingQuota_calculatesAccurateRemainingCapacity() {
        when(containerRepository.countByUserIdAndStatus(42L, Container.ContainerStatus.RUNNING)).thenReturn(1L);
        when(containerRepository.getTotalCpuCoresByUser(42L)).thenReturn(2L);
        when(containerRepository.getTotalRamBytesByUser(42L)).thenReturn(3L * GB);

        QuotaService.QuotaInfo info = quotaService.getRemainingQuota(student);
        assertEquals(2L, info.remainingContainers());
        assertEquals(2, info.remainingCpuCores());
        assertEquals(5L, info.remainingRamGb());
    }
}
