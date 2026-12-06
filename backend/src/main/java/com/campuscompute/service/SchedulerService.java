package com.campuscompute.service;

import com.campuscompute.dto.ContainerRequest;
import com.campuscompute.entity.Device;
import com.campuscompute.exception.NoDeviceAvailableException;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.scheduler.AdaptiveSchedulerStrategy;
import com.campuscompute.scheduler.FirstAvailableStrategy;
import com.campuscompute.scheduler.SchedulingStrategy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Scheduler Service - Core component for device selection
 * 
 * Selects the best device to run a container based on:
 * - Available resources
 * - Current load
 * - Upcoming lab reservations (novel contribution)
 * - Device reliability
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class SchedulerService {
    
    private final DeviceRepository deviceRepository;
    private final ReservationService reservationService;
    private final AdaptiveSchedulerStrategy adaptiveStrategy;
    private final FirstAvailableStrategy firstAvailableStrategy;
    private final com.campuscompute.websocket.WebSocketSessionManager sessionManager;
    
    @Value("${scheduler.strategy:adaptive}")
    private String strategyName;
    
    /**
     * Select the best device for a container request
     */
    public Device selectBestDevice(ContainerRequest request) {
        return selectBestDevice(request, (Long) null);
    }

    /**
     * Select the best device for a container request, optionally scoped to an organization
     */
    public Device selectBestDevice(ContainerRequest request, Long organizationId) {
        log.info("Selecting device for container request (org={}): {} cores, {} MB RAM",
            organizationId, request.getCpuCores(), request.getRamBytes() / (1024 * 1024));

        LocalDateTime now = LocalDateTime.now();
        List<Device> onlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> organizationId == null || (d.getOrganization() != null && organizationId.equals(d.getOrganization().getId())))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .filter(d -> !isDeviceBlockedByLabSchedule(d, now))
            .toList();

        if (onlineDevices.isEmpty()) {
            log.error("No unblocked online devices available (org={})", organizationId);
            throw new NoDeviceAvailableException(
                "No unblocked online devices available (all online nodes are either in closed labs, reserved by lab classes, or offline)");
        }

        log.info("Found {} eligible online devices", onlineDevices.size());

        SchedulingStrategy strategy = getStrategy();
        log.info("Using scheduling strategy: {}", strategy.getStrategyName());

        Device selectedDevice = strategy.selectDevice(onlineDevices, request);

        if (selectedDevice == null) {
            log.error("No suitable device found for request");
            throw new NoDeviceAvailableException(
                String.format("No device available with %d cores, %d MB RAM, %d MB disk",
                    request.getCpuCores(),
                    request.getRamBytes() / (1024 * 1024),
                    request.getDiskBytes() / (1024 * 1024))
            );
        }

        log.info("Selected device: {} ({})", selectedDevice.getId(), selectedDevice.getHostname());
        return selectedDevice;
    }

    /**
     * Select device with explicit strategy
     */
    public Device selectBestDevice(ContainerRequest request, String strategyName) {
        SchedulingStrategy strategy = getStrategyByName(strategyName);

        LocalDateTime now = LocalDateTime.now();
        List<Device> onlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .filter(d -> !isDeviceBlockedByLabSchedule(d, now))
            .toList();

        if (onlineDevices.isEmpty()) {
            throw new NoDeviceAvailableException("No online devices available");
        }

        Device selectedDevice = strategy.selectDevice(onlineDevices, request);

        if (selectedDevice == null) {
            throw new NoDeviceAvailableException("No suitable device found");
        }

        return selectedDevice;
    }

    /**
     * Calculate score for a device (for testing/debugging)
     */
    public double calculateDeviceScore(Device device, ContainerRequest request) {
        SchedulingStrategy strategy = getStrategy();
        return strategy.calculateDeviceScore(device, request);
    }

    /**
     * Calculate scores for all online devices (for debugging)
     */
    public List<DeviceScore> calculateAllDeviceScores(ContainerRequest request) {
        LocalDateTime now = LocalDateTime.now();
        List<Device> onlineDevices = deviceRepository.findOnlineDevicesWithLabDetails().stream()
            .filter(d -> Boolean.TRUE.equals(d.getEnabled()))
            .filter(d -> sessionManager.getSession(d.getId()).isPresent())
            .filter(d -> !isDeviceBlockedByLabSchedule(d, now))
            .toList();
        SchedulingStrategy strategy = getStrategy();

        return onlineDevices.stream()
            .map(device -> new DeviceScore(
                device.getId(),
                device.getHostname(),
                strategy.calculateDeviceScore(device, request)
            ))
            .sorted((a, b) -> Double.compare(b.score(), a.score()))  // Descending order
            .toList();
    }

    /**
     * Return human-readable reason if a device's assigned lab blocks allocation right now, or null if permitted.
     */
    public String getLabBlockReason(Device device, LocalDateTime now) {
        if (device == null || device.getLab() == null) {
            return null;
        }
        com.campuscompute.entity.Lab lab = device.getLab();
        if (!Boolean.TRUE.equals(lab.getIsActive())) {
            return "Lab '" + lab.getName() + "' is inactive";
        }
        if (lab.getFaculty() == null) {
            return "Lab '" + lab.getName() + "' has no assigned faculty (closed for resource pooling)";
        }
        if (reservationService.isLabBlockedAt(lab.getId(), now)) {
            return "Lab '" + lab.getName() + "' is currently booked by a class reservation";
        }
        return null;
    }

    private boolean isDeviceBlockedByLabSchedule(Device device, LocalDateTime now) {
        String reason = getLabBlockReason(device, now);
        if (reason != null) {
            log.info("Excluding device {} ({}): {}", device.getId(), device.getHostname(), reason);
            return true;
        }
        return false;
    }
    
    /**
     * Get currently configured strategy
     */
    private SchedulingStrategy getStrategy() {
        return getStrategyByName(strategyName);
    }
    
    /**
     * Get strategy by name
     */
    private SchedulingStrategy getStrategyByName(String name) {
        return switch (name.toLowerCase()) {
            case "adaptive", "reservation-aware" -> adaptiveStrategy;
            case "first-available", "simple" -> firstAvailableStrategy;
            default -> {
                log.warn("Unknown strategy '{}', using adaptive", name);
                yield adaptiveStrategy;
            }
        };
    }
    
    /**
     * Get available scheduling strategies
     */
    public List<String> getAvailableStrategies() {
        return List.of(
            adaptiveStrategy.getStrategyName(),
            firstAvailableStrategy.getStrategyName()
        );
    }
    
    /**
     * Device score record for debugging
     */
    public record DeviceScore(Long deviceId, String hostname, double score) {}
}
