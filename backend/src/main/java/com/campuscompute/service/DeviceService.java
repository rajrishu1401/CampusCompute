package com.campuscompute.service;

import com.campuscompute.entity.Container;
import com.campuscompute.entity.Device;
import com.campuscompute.entity.EnrollmentToken;
import com.campuscompute.entity.Organization;
import com.campuscompute.repository.ContainerRepository;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.EnrollmentTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Service for device (lab computer) management
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class DeviceService {

    private final DeviceRepository deviceRepository;
    private final com.campuscompute.service.OrganizationService organizationService;
    private final com.campuscompute.repository.OrganizationRepository organizationRepository;
    private final ContainerRepository containerRepository;
    private final EnrollmentTokenRepository enrollmentTokenRepository;
    private final com.campuscompute.websocket.WebSocketSessionManager sessionManager;

    @Value("${agent.heartbeat-timeout:90000}")
    private long heartbeatTimeoutMs;

    /**
     * Register a new device (agent enrollment)
     */
    public Device registerDevice(Device device) {
        log.info("Registering device: {}", device.getDeviceId());
        
        // Check if device already exists
        Optional<Device> existing = deviceRepository.findByDeviceId(device.getDeviceId());
        if (existing.isPresent()) {
            log.info("Device already registered, updating: {}", device.getDeviceId());
            Device existingDevice = existing.get();
            
            // Update hardware specs (may have changed)
            existingDevice.setHostname(device.getHostname());
            existingDevice.setLabName(device.getLabName());
            existingDevice.setIpAddress(device.getIpAddress());
            existingDevice.setTotalCpuCores(device.getTotalCpuCores());
            existingDevice.setTotalRamBytes(device.getTotalRamBytes());
            existingDevice.setTotalDiskBytes(device.getTotalDiskBytes());
            existingDevice.setAgentVersion(device.getAgentVersion());
            existingDevice.setDockerVersion(device.getDockerVersion());
            existingDevice.setStatus(Device.DeviceStatus.ONLINE);
            existingDevice.setLastHeartbeat(LocalDateTime.now());
            
            return deviceRepository.save(existingDevice);
        }
        
        // New device
        device.setStatus(Device.DeviceStatus.ONLINE);
        device.setLastHeartbeat(LocalDateTime.now());
        return deviceRepository.save(device);
    }

    /**
     * Register device with enrollment token (Phase 2: Multi-org support)
     * 
     * @param enrollmentToken The enrollment token from organization
     * @param queryString WebSocket query string with device info
     * @return Registered device
     */
    public Device registerDeviceWithToken(String enrollmentToken, String queryString) {
        String cleanToken = enrollmentToken != null ? enrollmentToken.trim() : "";
        log.info("Registering device with enrollment token: {}...", cleanToken.substring(0, Math.min(8, cleanToken.length())));
        
        // Parse query string for device info
        String deviceId = extractParamFromQuery(queryString, "deviceId");
        if (deviceId == null) {
            throw new IllegalArgumentException("Device ID required for enrollment");
        }

        Optional<Device> existing = deviceRepository.findByDeviceId(deviceId);
        Optional<EnrollmentToken> tokenOpt = enrollmentTokenRepository.findByTokenWithDetails(cleanToken);

        Organization organization = null;
        EnrollmentToken tokenEntity = null;

        if (tokenOpt.isPresent()) {
            tokenEntity = tokenOpt.get();
            if (Boolean.TRUE.equals(tokenEntity.getRevoked())) {
                throw new IllegalArgumentException("Enrollment token has been revoked");
            }
            if (tokenEntity.getExpiresAt().isBefore(LocalDateTime.now())) {
                throw new IllegalArgumentException("Enrollment token has expired");
            }
            if (Boolean.TRUE.equals(tokenEntity.getUsed())) {
                throw new IllegalArgumentException("Enrollment token has already been used");
            }
            organization = tokenEntity.getOrganization();
        } else if (existing.isPresent() && existing.get().getDeviceSecret() == null) {
            // One-time migration for pre-Option-B active devices without a deviceSecret yet
            log.info("Migrating active legacy device {} to deviceSecret", deviceId);
            organization = existing.get().getOrganization();
        } else {
            throw new IllegalArgumentException("Invalid or discarded enrollment token");
        }

        String issuedSecret = generateDeviceSecret();

        // Check if device already exists
        if (existing.isPresent()) {
            log.info("Device already registered: {}, issuing new deviceSecret", deviceId);
            Device device = existing.get();
            device.setStatus(Device.DeviceStatus.ONLINE);
            device.setLastHeartbeat(LocalDateTime.now());
            device.setDeviceSecret(issuedSecret);
            
            // Update organization if provided and different
            if (organization != null && !organization.equals(device.getOrganization())) {
                log.info("Updating device organization to: {}", organization.getCode());
                device.setOrganization(organization);
            }
            
            Device savedDevice = deviceRepository.save(device);
            if (tokenEntity != null) {
                tokenEntity.setUsed(true);
                tokenEntity.setUsedAt(LocalDateTime.now());
                tokenEntity.setDevice(savedDevice);
                enrollmentTokenRepository.save(tokenEntity);
            }
            return savedDevice;
        }
        
        // Create new device
        Device newDevice = new Device();
        newDevice.setDeviceId(deviceId);
        newDevice.setHostname(extractParamFromQuery(queryString, "hostname", deviceId));
        newDevice.setLabName("Unassigned");
        newDevice.setStatus(Device.DeviceStatus.ONLINE);
        newDevice.setEnabled(true);
        newDevice.setLastHeartbeat(LocalDateTime.now());
        newDevice.setDeviceSecret(issuedSecret);
        
        // Assign organization
        if (organization != null) {
            newDevice.setOrganization(organization);
            log.info("✅ Device will be assigned to organization: {}", organization.getCode());
        } else {
            log.warn("⚠️  Device registered without organization assignment");
        }
        
        // Default hardware specs (will be updated on first heartbeat)
        newDevice.setTotalCpuCores(4);
        newDevice.setTotalRamBytes(8L * 1024 * 1024 * 1024);  // 8GB
        newDevice.setTotalDiskBytes(100L * 1024 * 1024 * 1024); // 100GB
        newDevice.setUsedCpuCores(0);
        newDevice.setUsedRamBytes(0L);
        newDevice.setUsedDiskBytes(0L);
        newDevice.setCpuLoadPercent(0.0);
        newDevice.setRamLoadPercent(0.0);
        newDevice.setReliabilityScore(1.0);
        
        Device saved = deviceRepository.save(newDevice);
        log.info("✅ New device registered: {} (ID: {})", deviceId, saved.getId());

        if (tokenEntity != null) {
            tokenEntity.setUsed(true);
            tokenEntity.setUsedAt(LocalDateTime.now());
            tokenEntity.setDevice(saved);
            enrollmentTokenRepository.save(tokenEntity);
        }
        
        return saved;
    }
    
    private String generateDeviceSecret() {
        return java.util.UUID.randomUUID().toString() + "-" + java.util.UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * Ensure an existing device has a permanent deviceSecret (migrating legacy devices if needed)
     */
    public String ensureDeviceSecret(Long deviceId) {
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        if (device.getDeviceSecret() == null || device.getDeviceSecret().isBlank()) {
            device.setDeviceSecret(generateDeviceSecret());
            deviceRepository.save(device);
        }
        return device.getDeviceSecret();
    }

    /**
     * Helper to extract parameter from query string
     */
    private String extractParamFromQuery(String query, String paramName) {
        return extractParamFromQuery(query, paramName, null);
    }
    
    /**
     * Helper to extract parameter from query string with default value
     */
    private String extractParamFromQuery(String query, String paramName, String defaultValue) {
        if (query == null || query.isEmpty()) {
            return defaultValue;
        }
        
        String[] params = query.split("&");
        for (String param : params) {
            String[] keyValue = param.split("=");
            if (keyValue.length == 2 && paramName.equals(keyValue[0])) {
                return keyValue[1];
            }
        }
        
        return defaultValue;
    }

    /**
     * Update device heartbeat (agent health check)
     */
    public void updateHeartbeat(String deviceId, Double cpuLoad, Double ramLoad, 
                                Integer usedCpuCores, Long usedRamBytes) {
        log.debug("Heartbeat from device: {}", deviceId);
        
        Device device = deviceRepository.findByDeviceId(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setLastHeartbeat(LocalDateTime.now());
        device.setStatus(Device.DeviceStatus.ONLINE);
        device.setCpuLoadPercent(cpuLoad);
        device.setRamLoadPercent(ramLoad);
        device.setUsedCpuCores(usedCpuCores);
        device.setUsedRamBytes(usedRamBytes);
        
        deviceRepository.save(device);
    }

    /**
     * Get device by ID
     */
    public Optional<Device> getDeviceById(Long id) {
        return deviceRepository.findById(id);
    }

    /**
     * Get device by device ID
     */
    public Optional<Device> getDeviceByDeviceId(String deviceId) {
        return deviceRepository.findByDeviceId(deviceId);
    }

    /**
     * Get all devices
     */
    public List<Device> getAllDevices() {
        return deviceRepository.findAll();
    }

    /**
     * Get online devices
     */
    public List<Device> getOnlineDevices() {
        return deviceRepository.findByStatusAndEnabledTrue(Device.DeviceStatus.ONLINE);
    }

    /**
     * Get devices by lab
     */
    public List<Device> getDevicesByLab(String labName) {
        return deviceRepository.findByLabName(labName);
    }

    /**
     * Get online devices in a specific lab
     */
    public List<Device> getOnlineDevicesByLab(String labName) {
        return deviceRepository.findByLabNameAndStatusAndEnabledTrue(
            labName, Device.DeviceStatus.ONLINE
        );
    }

    public void updateDeviceIp(Long deviceId, String ipAddress) {
        if (ipAddress == null || ipAddress.isBlank()) {
            return;
        }
        deviceRepository.findById(deviceId).ifPresent(device -> {
            if (!ipAddress.equals(device.getIpAddress())) {
                device.setIpAddress(ipAddress.trim());
                deviceRepository.save(device);
            }
        });
    }

    /**
     * Sync real device hardware capacities, load percentages, and versions reported by the agent
     */
    public void updateDeviceTelemetry(
        Long deviceId,
        Integer totalCpuCores,
        Long totalRamBytes,
        Long totalDiskBytes,
        Double cpuLoadPercent,
        Double ramLoadPercent,
        String agentVersion,
        String dockerVersion
    ) {
        deviceRepository.findById(deviceId).ifPresent(device -> {
            boolean changed = false;
            if (totalCpuCores != null && totalCpuCores > 0 && !totalCpuCores.equals(device.getTotalCpuCores())) {
                device.setTotalCpuCores(totalCpuCores);
                changed = true;
            }
            if (totalRamBytes != null && totalRamBytes > 0 && !totalRamBytes.equals(device.getTotalRamBytes())) {
                device.setTotalRamBytes(totalRamBytes);
                changed = true;
            }
            if (totalDiskBytes != null && totalDiskBytes > 0 && !totalDiskBytes.equals(device.getTotalDiskBytes())) {
                device.setTotalDiskBytes(totalDiskBytes);
                changed = true;
            }
            if (cpuLoadPercent != null) {
                device.setCpuLoadPercent(cpuLoadPercent);
                changed = true;
            }
            if (ramLoadPercent != null) {
                device.setRamLoadPercent(ramLoadPercent);
                changed = true;
            }
            if (agentVersion != null && !agentVersion.isBlank() && !agentVersion.equals(device.getAgentVersion())) {
                device.setAgentVersion(agentVersion.trim());
                changed = true;
            }
            if (dockerVersion != null && !dockerVersion.isBlank() && !dockerVersion.equals(device.getDockerVersion())) {
                device.setDockerVersion(dockerVersion.trim());
                changed = true;
            }
            if (changed) {
                deviceRepository.save(device);
            }
        });
    }

    /**
     * Reconcile database container statuses with the live running Docker containers reported by the agent.
     * Prevents OTA restarts or brief network drops from leaving running Docker containers marked STOPPED.
     */
    public void syncRunningContainers(Long deviceId, List<java.util.Map<String, Object>> runningContainers,
                                      com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        if (runningContainers == null) {
            return;
        }
        Device device = deviceRepository.findById(deviceId).orElse(null);
        if (device == null) {
            return;
        }

        java.util.Map<String, java.util.Map<String, Object>> liveByDockerId = new java.util.HashMap<>();
        for (java.util.Map<String, Object> item : runningContainers) {
            Object cidObj = item.get("container_id");
            if (cidObj != null) {
                liveByDockerId.put(cidObj.toString(), item);
            }
        }

        List<Container> deviceContainers = containerRepository.findByDeviceId(deviceId);
        int actualCpu = 0;
        long actualRam = 0L;
        long actualDisk = 0L;
        LocalDateTime now = LocalDateTime.now();

        for (Container c : deviceContainers) {
            String dockerId = c.getContainerId();
            java.util.Map<String, Object> liveInfo = dockerId != null ? liveByDockerId.get(dockerId) : null;

            if (liveInfo != null) {
                if (c.getStatus() != Container.ContainerStatus.RUNNING
                        && c.getStatus() != Container.ContainerStatus.STOPPING
                        && c.getStatus() != Container.ContainerStatus.DELETED) {
                    log.info("Restoring container {} ({}) to RUNNING from live Docker sync on device {}",
                        c.getId(), c.getContainerName(), deviceId);
                    c.setStatus(Container.ContainerStatus.RUNNING);
                    if (c.getStartedAt() == null) {
                        c.setStartedAt(now);
                    }
                    c.setStoppedAt(null);
                }
                Object pmObj = liveInfo.get("port_mappings");
                if (pmObj instanceof java.util.Map<?, ?> pm && !pm.isEmpty()) {
                    try {
                        c.setPortMappingsJson(objectMapper.writeValueAsString(pm));
                    } catch (Exception ignored) {
                    }
                }
                Object tunnelsObj = liveInfo.get("active_tunnels");
                if (tunnelsObj instanceof java.util.Map<?, ?> tMap && !tMap.isEmpty()) {
                    try {
                        c.setServiceUrlsJson(objectMapper.writeValueAsString(tMap));
                    } catch (Exception ignored) {
                    }
                } else if (c.getServiceUrlsJson() != null) {
                    // Agent restarted or rebooted and old ephemeral quick tunnels no longer exist
                    c.setServiceUrlsJson(null);
                }
                containerRepository.save(c);
            } else if (c.getStatus() == Container.ContainerStatus.RUNNING) {
                // Container exited in Docker without a STOP_CONTAINER message
                log.info("Container {} no longer running in Docker on device {} -> marking STOPPED", c.getId(), deviceId);
                c.setStatus(Container.ContainerStatus.STOPPED);
                c.setStoppedAt(now);
                c.setServiceUrlsJson(null);
                containerRepository.save(c);
            }

            if (c.getStatus() == Container.ContainerStatus.RUNNING
                    || c.getStatus() == Container.ContainerStatus.CREATING
                    || c.getStatus() == Container.ContainerStatus.RESTARTING) {
                actualCpu += c.getAllocatedCpuCores() != null ? c.getAllocatedCpuCores() : 0;
                actualRam += c.getAllocatedRamBytes() != null ? c.getAllocatedRamBytes() : 0L;
                actualDisk += c.getAllocatedDiskBytes() != null ? c.getAllocatedDiskBytes() : 0L;
            }
        }

        if (!Integer.valueOf(actualCpu).equals(device.getUsedCpuCores())
                || !Long.valueOf(actualRam).equals(device.getUsedRamBytes())
                || !Long.valueOf(actualDisk).equals(device.getUsedDiskBytes())) {
            device.setUsedCpuCores(actualCpu);
            device.setUsedRamBytes(actualRam);
            device.setUsedDiskBytes(actualDisk);
            deviceRepository.save(device);
        }
    }

    /**
     * Find available devices with sufficient resources
     */
    public List<Device> findAvailableDevices(Integer cpuCores, Long ramBytes) {
        return deviceRepository.findAvailableDevices(
            cpuCores, ramBytes, 80.0, 80.0
        );
    }

    /**
     * Update device status (by ID)
     */
    public void updateDeviceStatus(Long deviceId, Device.DeviceStatus status) {
        log.info("Updating device {} status to {}", deviceId, status);
        
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        if (status == Device.DeviceStatus.OFFLINE) {
            markDeviceOfflineInternal(device);
        } else {
            device.setStatus(status);
            deviceRepository.save(device);
        }
    }
    
    /**
     * Update device status (by device ID string)
     */
    public void updateDeviceStatus(String deviceId, Device.DeviceStatus status) {
        log.info("Updating device {} status to {}", deviceId, status);
        
        Device device = deviceRepository.findByDeviceId(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        if (status == Device.DeviceStatus.OFFLINE) {
            markDeviceOfflineInternal(device);
        } else {
            device.setStatus(status);
            deviceRepository.save(device);
        }
    }
    
    /**
     * Update last heartbeat timestamp
     */
    public void updateLastHeartbeat(Long deviceId) {
        log.debug("Updating heartbeat for device ID: {}", deviceId);
        
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setLastHeartbeat(LocalDateTime.now());
        if (device.getStatus() == Device.DeviceStatus.OFFLINE) {
            device.setStatus(Device.DeviceStatus.ONLINE);
        }
        deviceRepository.save(device);
    }

    /**
     * Enable device
     */
    public void enableDevice(Long deviceId) {
        log.info("Enabling device ID: {}", deviceId);
        
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setEnabled(true);
        deviceRepository.save(device);
    }

    /**
     * Disable device
     */
    public void disableDevice(Long deviceId) {
        log.info("Disabling device ID: {}", deviceId);
        
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setEnabled(false);
        device.setStatus(Device.DeviceStatus.MAINTENANCE);
        deviceRepository.save(device);
    }

    /**
     * Allocate resources on device
     */
    public void allocateResources(Long deviceId, Integer cpuCores, Long ramBytes, Long diskBytes) {
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setUsedCpuCores(device.getUsedCpuCores() + cpuCores);
        device.setUsedRamBytes(device.getUsedRamBytes() + ramBytes);
        device.setUsedDiskBytes(device.getUsedDiskBytes() + diskBytes);
        
        deviceRepository.save(device);
    }

    /**
     * Release resources on device
     */
    public void releaseResources(Long deviceId, Integer cpuCores, Long ramBytes, Long diskBytes) {
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        device.setUsedCpuCores(Math.max(0, device.getUsedCpuCores() - cpuCores));
        device.setUsedRamBytes(Math.max(0, device.getUsedRamBytes() - ramBytes));
        device.setUsedDiskBytes(Math.max(0, device.getUsedDiskBytes() - diskBytes));
        
        deviceRepository.save(device);
    }

    private void markDeviceOfflineInternal(Device device) {
        device.setStatus(Device.DeviceStatus.OFFLINE);
        device.setUsedCpuCores(0);
        device.setUsedRamBytes(0L);
        device.setUsedDiskBytes(0L);
        deviceRepository.save(device);

        List<Container> activeContainers = containerRepository.findByDeviceIdAndStatusIn(
            device.getId(),
            List.of(
                Container.ContainerStatus.RUNNING,
                Container.ContainerStatus.CREATING,
                Container.ContainerStatus.RESTARTING,
                Container.ContainerStatus.STOPPING
            )
        );

        LocalDateTime now = LocalDateTime.now();
        for (Container container : activeContainers) {
            log.info("Marking container {} as STOPPED because device {} went OFFLINE",
                container.getId(), device.getDeviceId());
            container.setStatus(Container.ContainerStatus.STOPPED);
            container.setStoppedAt(now);
            container.setServiceUrlsJson(null);
            containerRepository.save(container);
        }

        sessionManager.getSession(device.getId()).ifPresent(session -> {
            try {
                session.close(org.springframework.web.socket.CloseStatus.SESSION_NOT_RELIABLE);
            } catch (Exception ignored) {
            }
            sessionManager.removeSessionByDeviceId(device.getId());
        });
    }

    /**
     * Reconcile any containers still marked active on devices that are already OFFLINE
     */
    private void reconcileOfflineDeviceContainers() {
        List<Container> orphaned = containerRepository.findActiveContainersOnOfflineDevices();
        if (orphaned.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (Container container : orphaned) {
            Device device = container.getDevice();
            log.info("Reconciling container {} on offline device {} -> STOPPED",
                container.getId(), device != null ? device.getDeviceId() : "unknown");
            container.setStatus(Container.ContainerStatus.STOPPED);
            container.setStoppedAt(now);
            container.setServiceUrlsJson(null);
            containerRepository.save(container);

            if (device != null && (device.getUsedCpuCores() > 0 || device.getUsedRamBytes() > 0 || device.getUsedDiskBytes() > 0)) {
                device.setUsedCpuCores(0);
                device.setUsedRamBytes(0L);
                device.setUsedDiskBytes(0L);
                deviceRepository.save(device);
            }
        }
    }

    /**
     * Scheduled check every 30 seconds to mark devices offline if heartbeats stop
     * (handles abrupt shutdowns, sleep, or dropped network connections).
     */
    @Scheduled(fixedRate = 30000)
    public void checkStaleDevices() {
        int timeoutSeconds = (int) Math.max(45L, heartbeatTimeoutMs / 1000L);
        markStaleDevicesOffline(timeoutSeconds);
        reconcileOfflineDeviceContainers();
    }

    /**
     * On server startup, mark any previously online devices whose heartbeat is stale as offline.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void cleanupStaleDevicesOnStartup() {
        int timeoutSeconds = (int) Math.max(45L, heartbeatTimeoutMs / 1000L);
        markStaleDevicesOffline(timeoutSeconds);
        reconcileOfflineDeviceContainers();
    }

    /**
     * Mark stale devices as offline (haven't sent heartbeat)
     */
    public void markStaleDevicesOffline(int timeoutSeconds) {
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(timeoutSeconds);
        List<Device> staleDevices = deviceRepository.findStaleDevices(threshold);
        
        for (Device device : staleDevices) {
            log.warn("Marking device offline (stale heartbeat > {}s): {} (ID: {})",
                timeoutSeconds, device.getDeviceId(), device.getId());
            markDeviceOfflineInternal(device);
        }
    }

    /**
     * Get total available resources across all online devices
     */
    public ResourceStats getTotalAvailableResources() {
        Long totalCpu = deviceRepository.getTotalAvailableCpuCores();
        Long totalRam = deviceRepository.getTotalAvailableRamBytes();
        
        return new ResourceStats(
            totalCpu != null ? totalCpu : 0L,
            totalRam != null ? totalRam : 0L
        );
    }

    /**
     * Delete device
     */
    public void deleteDevice(Long deviceId) {
        log.info("Deleting device ID: {}", deviceId);
        
        Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new IllegalArgumentException("Device not found: " + deviceId));
        
        if (device.getOrganization() != null) {
            organizationService.deleteOrganizationDevice(device.getOrganization().getId(), deviceId);
        } else {
            List<Container> containers = containerRepository.findByDeviceId(deviceId);
            if (!containers.isEmpty()) {
                containerRepository.deleteAll(containers);
                containerRepository.flush();
                log.info("Removed {} container record(s) for device {} from database", containers.size(), deviceId);
            }
            sessionManager.removeSessionByDeviceId(deviceId);
            enrollmentTokenRepository.deleteByDeviceId(deviceId);
            deviceRepository.delete(device);
        }
    }

    /**
     * Resource statistics holder
     */
    public record ResourceStats(Long availableCpuCores, Long availableRamBytes) {}
}
