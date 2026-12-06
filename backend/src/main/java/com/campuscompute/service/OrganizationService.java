package com.campuscompute.service;

import com.campuscompute.dto.EnrollmentTokenResponse;
import com.campuscompute.dto.OrganizationRegisterRequest;
import com.campuscompute.dto.StudentBulkUploadRequest;
import com.campuscompute.entity.EnrollmentToken;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.User;
import com.campuscompute.exception.ResourceNotFoundException;
import com.campuscompute.repository.OrganizationRepository;
import com.campuscompute.repository.UserRepository;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.ContainerRepository;
import com.campuscompute.repository.EnrollmentTokenRepository;
import com.campuscompute.repository.LabRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Service for managing organizations
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final UserRepository userRepository;
    private final DeviceRepository deviceRepository;
    private final ContainerRepository containerRepository;
    private final EnrollmentTokenRepository enrollmentTokenRepository;
    private final LabRepository labRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.campuscompute.websocket.WebSocketSessionManager sessionManager;

    @Value("${app.backend-url:http://localhost:8081}")
    private String backendUrl;

    /**
     * Register a new organization with admin user
     */
    @Transactional
    public Organization registerOrganization(OrganizationRegisterRequest request) {
        log.info("Registering organization: {}", request.getCode());

        // Validate uniqueness
        if (organizationRepository.existsByCode(request.getCode())) {
            throw new IllegalArgumentException("Organization code already exists");
        }

        if (organizationRepository.existsByContactEmail(request.getContactEmail())) {
            throw new IllegalArgumentException("Contact email already registered");
        }

        if (userRepository.existsByUsername(request.getAdminUsername())) {
            throw new IllegalArgumentException("Admin username already exists");
        }

        if (userRepository.existsByEmail(request.getAdminEmail())) {
            throw new IllegalArgumentException("Admin email already exists");
        }

        // Create organization
        Organization organization = new Organization();
        organization.setName(request.getName());
        organization.setCode(request.getCode().toUpperCase());
        String cleanDomain = (request.getDomain() != null && !request.getDomain().isBlank())
            ? request.getDomain().trim().replaceFirst("^@", "").toLowerCase()
            : null;
        organization.setDomain(cleanDomain);
        organization.setContactEmail(request.getContactEmail());
        organization.setContactPhone(request.getContactPhone());
        organization.setAddress(request.getAddress());
        organization.setActive(true);
        organization.setSubscriptionTier(Organization.SubscriptionTier.FREE);

        organization = organizationRepository.save(organization);
        log.info("Organization created with ID: {}", organization.getId());

        // Create admin user
        User admin = new User();
        admin.setUsername(request.getAdminUsername());
        admin.setEmail(request.getAdminEmail());
        admin.setPasswordHash(passwordEncoder.encode(request.getAdminPassword()));
        admin.setFullName(request.getAdminFullName());
        admin.setRole(User.UserRole.ORG_ADMIN);
        admin.setUserType(User.UserType.ORG_ADMIN);
        admin.setOrganization(organization);
        admin.setActive(true);
        admin.setApproved(true);

        userRepository.save(admin);
        log.info("Admin user created for organization: {}", organization.getCode());

        return organization;
    }

    /**
     * Get organization by ID
     */
    public Organization getOrganizationById(Long id) {
        return organizationRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
    }

    /**
     * Get organization by code
     */
    public Optional<Organization> getOrganizationByCode(String code) {
        return organizationRepository.findByCode(code.toUpperCase());
    }

    /**
     * Update organization details
     */
    @Transactional
    public Organization updateOrganization(Long id, Organization updatedOrg) {
        Organization org = getOrganizationById(id);

        if (updatedOrg.getName() != null) {
            org.setName(updatedOrg.getName());
        }
        if (updatedOrg.getContactEmail() != null) {
            org.setContactEmail(updatedOrg.getContactEmail());
        }
        if (updatedOrg.getContactPhone() != null) {
            org.setContactPhone(updatedOrg.getContactPhone());
        }
        if (updatedOrg.getAddress() != null) {
            org.setAddress(updatedOrg.getAddress());
        }
        if (updatedOrg.getLogoUrl() != null) {
            org.setLogoUrl(updatedOrg.getLogoUrl());
        }

        return organizationRepository.save(org);
    }

    /**
     * Generate device enrollment token and persist in database
     */
    @Transactional
    public EnrollmentTokenResponse generateEnrollmentToken(Long organizationId) {
        Organization org = getOrganizationById(organizationId);

        String token = UUID.randomUUID().toString();
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(10);

        EnrollmentToken enrollmentToken = new EnrollmentToken();
        enrollmentToken.setToken(token);
        enrollmentToken.setOrganization(org);
        enrollmentToken.setExpiresAt(expiresAt);
        enrollmentToken.setUsed(false);
        enrollmentToken.setRevoked(false);
        enrollmentTokenRepository.save(enrollmentToken);

        String installScript = generateInstallScript(token);

        return new EnrollmentTokenResponse(
            token,
            org.getId(),
            org.getCode(),
            expiresAt,
            installScript,
            backendUrl
        );
    }

    /**
     * Generate agent installation script
     */
    private String generateInstallScript(String token) {
        String cleanBackendUrl = backendUrl.replaceAll("/+$", "");
        String brokerWsUrl = cleanBackendUrl.replaceFirst("^http", "ws");
        return String.format("""
            #!/bin/bash
            # CampusCompute Agent Installer
            # Generated: %s
            
            ENROLLMENT_TOKEN="%s"
            BACKEND_URL="%s"
            BROKER_WS_URL="%s"
            
            # Check if running as root
            if [ "$EUID" -ne 0 ]; then
                echo "Please run as root: sudo bash install.sh"
                exit 1
            fi
            
            echo "Installing CampusCompute Agent..."
            
            # Install Docker
            if ! command -v docker &> /dev/null; then
                echo "Installing Docker..."
                curl -fsSL https://get.docker.com | sh
                systemctl enable docker
                systemctl start docker
            else
                echo "Docker already installed"
            fi
            
            # Install Python
            apt-get update
            apt-get install -y python3 python3-pip wget
            
            # Download agent
            echo "Downloading agent..."
            mkdir -p /opt/campuscompute
            wget ${BACKEND_URL}/download/agent.tar.gz -O /tmp/agent.tar.gz
            tar -xzf /tmp/agent.tar.gz -C /opt/campuscompute
            
            # Install dependencies
            cd /opt/campuscompute/agent
            pip3 install -r requirements.txt
            
            # Configure agent
            cat > config.yaml <<EOF
            broker:
              url: "${BROKER_WS_URL}/ws/agent"
              enrollment_token: "${ENROLLMENT_TOKEN}"
            
            docker:
              socket: "unix:///var/run/docker.sock"
            
            logging:
              level: "INFO"
              file: "/var/log/campuscompute/agent.log"
            EOF
            
            # Create log directory
            mkdir -p /var/log/campuscompute
            
            # Create systemd service
            cat > /etc/systemd/system/campuscompute-agent.service <<EOF
            [Unit]
            Description=CampusCompute Agent
            After=docker.service
            
            [Service]
            Type=simple
            User=root
            WorkingDirectory=/opt/campuscompute/agent
            ExecStart=/usr/bin/python3 /opt/campuscompute/agent/src/main.py
            Restart=always
            RestartSec=10
            
            [Install]
            WantedBy=multi-user.target
            EOF
            
            # Start service
            systemctl daemon-reload
            systemctl enable campuscompute-agent
            systemctl start campuscompute-agent
            
            echo ""
            echo "======================================"
            echo "CampusCompute Agent installed successfully!"
            echo "Device will appear in dashboard shortly."
            echo "======================================"
            """,
            LocalDateTime.now(),
            token,
            cleanBackendUrl,
            brokerWsUrl
        );
    }

    /**
     * Bulk register students from CSV
     */
    @Transactional
    public Map<String, Object> bulkRegisterStudents(Long organizationId, StudentBulkUploadRequest request) {
        log.info("Bulk registering {} students for organization {}", 
            request.getStudents().size(), organizationId);

        Organization org = getOrganizationById(organizationId);
        String orgDomain = (org.getDomain() != null && !org.getDomain().isBlank())
            ? org.getDomain().trim().replaceFirst("^@", "").toLowerCase()
            : null;

        List<Map<String, Object>> createdStudents = new ArrayList<>();
        List<String> skippedReasons = new ArrayList<>();

        for (StudentBulkUploadRequest.StudentData data : request.getStudents()) {
            try {
                String email = data.getEmail() != null ? data.getEmail().trim().toLowerCase() : "";
                String studentId = data.getStudentId() != null ? data.getStudentId().trim() : "";

                if (studentId.isEmpty() || email.isEmpty()) {
                    skippedReasons.add("Row skipped: missing student ID or email");
                    continue;
                }

                // Validate email domain if org has a domain configured (allows exact domain or subdomain e.g. stu.upes.ac.in)
                if (orgDomain != null) {
                    int atIdx = email.indexOf('@');
                    String emailDomain = atIdx >= 0 ? email.substring(atIdx + 1) : "";
                    boolean domainMatches = emailDomain.equals(orgDomain) || emailDomain.endsWith("." + orgDomain);
                    if (!domainMatches) {
                        log.warn("Skipping student {}: email domain mismatch (expected @{})", studentId, orgDomain);
                        skippedReasons.add(studentId + " (" + email + "): email must end with @" + orgDomain);
                        continue;
                    }
                }

                // Check if student already exists by email or username
                if (userRepository.existsByEmail(email)) {
                    log.warn("Skipping student {}: email already exists", studentId);
                    skippedReasons.add(studentId + " (" + email + "): email already exists");
                    continue;
                }
                if (userRepository.existsByUsername(studentId)) {
                    log.warn("Skipping student {}: username/student ID already exists", studentId);
                    skippedReasons.add(studentId + ": student ID already exists");
                    continue;
                }

                // Generate temporary password BEFORE encoding
                String temporaryPassword = generateTemporaryPassword();

                User student = new User();
                student.setUsername(studentId); // Use student ID as username
                student.setStudentId(studentId);
                student.setEmail(email);
                student.setFullName(data.getFullName() != null ? data.getFullName().trim() : studentId);
                student.setDepartment(data.getDepartment());
                student.setPasswordHash(passwordEncoder.encode(temporaryPassword));
                student.setRole(User.UserRole.STUDENT);
                student.setUserType(User.UserType.STUDENT);
                student.setOrganization(org);
                student.setActive(true);
                student.setApproved(false); // Requires first-time login

                // Apply org-level quotas
                student.setMaxContainers(org.getMaxContainersPerStudent());
                student.setMaxCpuCores(org.getMaxCpuCoresPerStudent());
                student.setMaxRamGb(org.getMaxRamGbPerStudent());

                User saved = userRepository.save(student);
                
                // Return student info WITH temporary password
                Map<String, Object> studentInfo = new HashMap<>();
                studentInfo.put("id", saved.getId());
                studentInfo.put("studentId", saved.getStudentId());
                studentInfo.put("username", saved.getUsername());
                studentInfo.put("email", saved.getEmail());
                studentInfo.put("fullName", saved.getFullName());
                studentInfo.put("temporaryPassword", temporaryPassword);
                
                createdStudents.add(studentInfo);

                log.info("Student created: {} (password will be displayed to admin)", studentId);

            } catch (Exception e) {
                log.error("Failed to create student {}: {}", data.getStudentId(), e.getMessage());
                skippedReasons.add(data.getStudentId() + ": " + e.getMessage());
            }
        }

        log.info("Successfully created {} out of {} students ({} skipped)", 
            createdStudents.size(), request.getStudents().size(), skippedReasons.size());

        return Map.of(
            "totalRequested", request.getStudents().size(),
            "totalCreated", createdStudents.size(),
            "students", createdStudents,
            "skipped", skippedReasons
        );
    }

    /**
     * Generate temporary password for new students
     */
    private String generateTemporaryPassword() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * Get all organizations (ROOT access)
     */
    public List<Organization> getAllOrganizations() {
        return organizationRepository.findAll();
    }

    /**
     * Get organization statistics for dashboard
     */
    public com.campuscompute.dto.OrganizationStatsResponse getOrganizationStats(Long organizationId) {
        log.info("Getting statistics for organization {}", organizationId);

        Organization org = getOrganizationById(organizationId);

        // Get device statistics
        Long totalDevices = deviceRepository.countByOrganizationId(organizationId);
        Long onlineDevices = deviceRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Device.DeviceStatus.ONLINE
        );
        Long offlineDevices = deviceRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Device.DeviceStatus.OFFLINE
        );
        Long busyDevices = deviceRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Device.DeviceStatus.BUSY
        );
        Long maintenanceDevices = deviceRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Device.DeviceStatus.MAINTENANCE
        );

        // Get student statistics
        Long totalStudents = userRepository.countByOrganizationIdAndUserType(
            organizationId, com.campuscompute.entity.User.UserType.STUDENT
        );
        Long approvedStudents = userRepository.countByOrganizationIdAndUserTypeAndApprovedTrue(
            organizationId, com.campuscompute.entity.User.UserType.STUDENT
        );
        Long pendingStudents = totalStudents - approvedStudents;

        // Get container statistics
        Long totalContainers = containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.RUNNING
        ) + containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.STOPPED
        ) + containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.PENDING
        );

        Long runningContainers = containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.RUNNING
        );
        Long stoppedContainers = containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.STOPPED
        );
        Long pendingContainers = containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.PENDING
        );
        Long failedContainers = containerRepository.countByOrganizationIdAndStatus(
            organizationId, com.campuscompute.entity.Container.ContainerStatus.FAILED
        );

        // Get resource statistics
        List<com.campuscompute.entity.Device> devices = deviceRepository.findByOrganizationId(organizationId);
        
        Long totalCpu = devices.stream()
            .mapToLong(d -> d.getTotalCpuCores() != null ? d.getTotalCpuCores() : 0)
            .sum();
        Long usedCpu = devices.stream()
            .mapToLong(d -> d.getUsedCpuCores() != null ? d.getUsedCpuCores() : 0)
            .sum();
        Long totalRam = devices.stream()
            .mapToLong(d -> d.getTotalRamBytes() != null ? d.getTotalRamBytes() : 0)
            .sum();
        Long usedRam = devices.stream()
            .mapToLong(d -> d.getUsedRamBytes() != null ? d.getUsedRamBytes() : 0)
            .sum();

        Double cpuUtil = totalCpu > 0 ? (usedCpu * 100.0 / totalCpu) : 0.0;
        Double ramUtil = totalRam > 0 ? (usedRam * 100.0 / totalRam) : 0.0;

        // Build response
        com.campuscompute.dto.OrganizationStatsResponse response = new com.campuscompute.dto.OrganizationStatsResponse();
        response.setOrganizationId(org.getId());
        response.setOrganizationName(org.getName());
        response.setOrganizationCode(org.getCode());

        response.setDevices(new com.campuscompute.dto.OrganizationStatsResponse.DeviceStats(
            totalDevices, onlineDevices, offlineDevices, busyDevices, maintenanceDevices
        ));

        response.setStudents(new com.campuscompute.dto.OrganizationStatsResponse.StudentStats(
            totalStudents, approvedStudents, approvedStudents, pendingStudents
        ));

        response.setContainers(new com.campuscompute.dto.OrganizationStatsResponse.ContainerStats(
            totalContainers, runningContainers, stoppedContainers, pendingContainers, failedContainers
        ));

        response.setResources(new com.campuscompute.dto.OrganizationStatsResponse.ResourceStats(
            totalCpu, usedCpu, totalCpu - usedCpu,
            totalRam, usedRam, totalRam - usedRam,
            cpuUtil, ramUtil
        ));

        return response;
    }

    /**
     * Get organization devices with statistics
     */
    public java.util.List<com.campuscompute.dto.DeviceDetailsResponse> getOrganizationDevicesWithStats(Long organizationId) {
        log.info("Getting devices with stats for organization {}", organizationId);

        java.util.List<com.campuscompute.entity.Device> devices = deviceRepository.findByOrganizationId(organizationId);
        java.util.List<com.campuscompute.dto.DeviceDetailsResponse> responses = new java.util.ArrayList<>();

        for (com.campuscompute.entity.Device device : devices) {
            // Get active container count
            Long containerCount = containerRepository.countByDeviceIdAndStatus(
                device.getId(), 
                com.campuscompute.entity.Container.ContainerStatus.RUNNING
            );

            com.campuscompute.dto.DeviceDetailsResponse response = 
                com.campuscompute.dto.DeviceDetailsResponse.fromDevice(device, containerCount.intValue());

            responses.add(response);
        }

        return responses;
    }

    /**
     * Get organization students with statistics
     */
    public java.util.List<com.campuscompute.dto.StudentDetailsResponse> getOrganizationStudentsWithStats(Long organizationId) {
        log.info("Getting students with stats for organization {}", organizationId);

        java.util.List<com.campuscompute.entity.User> students = 
            userRepository.findByOrganizationIdAndUserType(
                organizationId, 
                com.campuscompute.entity.User.UserType.STUDENT
            );

        java.util.List<com.campuscompute.dto.StudentDetailsResponse> responses = new java.util.ArrayList<>();

        for (com.campuscompute.entity.User student : students) {
            // Get container statistics
            Long totalContainers = containerRepository.countByUserId(student.getId());
            Long runningContainers = containerRepository.countByUserIdAndStatus(
                student.getId(),
                com.campuscompute.entity.Container.ContainerStatus.RUNNING
            );

            // Get resource usage
            Long cpuUsed = containerRepository.getTotalCpuCoresByUser(student.getId());
            Long ramUsed = containerRepository.getTotalRamBytesByUser(student.getId());

            com.campuscompute.dto.StudentDetailsResponse response = 
                com.campuscompute.dto.StudentDetailsResponse.fromUser(
                    student,
                    totalContainers != null ? totalContainers.intValue() : 0,
                    runningContainers != null ? runningContainers.intValue() : 0,
                    cpuUsed,
                    ramUsed
                );

            responses.add(response);
        }

        return responses;
    }

    /**
     * Delete an organization device
     */
    @Transactional
    public void deleteOrganizationDevice(Long organizationId, Long deviceId) {
        log.info("Deleting device {} for organization {}", deviceId, organizationId);

        com.campuscompute.entity.Device device = deviceRepository.findById(deviceId)
            .orElseThrow(() -> new com.campuscompute.exception.ResourceNotFoundException("Device not found with id: " + deviceId));

        if (device.getOrganization() == null || !device.getOrganization().getId().equals(organizationId)) {
            throw new IllegalArgumentException("Device does not belong to your organization");
        }

        // Find all containers assigned to this device (running, stopped, failed, deleted)
        java.util.List<com.campuscompute.entity.Container> containers = containerRepository.findByDeviceId(deviceId);

        // Tell connected agent to clean up all local Docker containers/resources, stop itself, and disconnect
        if (sessionManager != null) {
            sessionManager.getSession(deviceId).ifPresent(session -> {
                try {
                    com.campuscompute.dto.AgentMessage stopMessage = 
                        com.campuscompute.dto.AgentMessage.stopAgent(deviceId, "Device deleted from organization by administrator");
                    String json = new com.fasterxml.jackson.databind.ObjectMapper()
                        .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                        .writeValueAsString(stopMessage);
                    session.sendMessage(new org.springframework.web.socket.TextMessage(json));
                    log.info("Sent STOP_AGENT command to device {} (cleanup {} container(s))", deviceId, containers.size());

                    // Allow message to be transmitted before closing
                    Thread.sleep(800);
                    if (session.isOpen()) {
                        session.close(org.springframework.web.socket.CloseStatus.POLICY_VIOLATION.withReason("Device removed by administrator"));
                    }
                } catch (Exception e) {
                    log.warn("Failed to notify agent {} before disconnect: {}", deviceId, e.getMessage());
                }
                sessionManager.removeSessionByDeviceId(deviceId);
            });
        }

        // Remove all containers on this device from the database
        if (!containers.isEmpty()) {
            containerRepository.deleteAll(containers);
            containerRepository.flush();
            log.info("Removed {} container record(s) for deleted device {} from database", containers.size(), deviceId);
        }

        // Clear device secret & discard enrollment tokens so neither can ever be reused
        device.setDeviceSecret(null);
        deviceRepository.save(device);
        enrollmentTokenRepository.deleteByDeviceId(deviceId);
        log.info("Discarded enrollment token(s) and cleared device secret for deleted device {}", deviceId);

        deviceRepository.delete(device);
        log.info("✅ Device {} (ID: {}) successfully deleted from organization {}", device.getHostname(), deviceId, organizationId);
    }

    /**
     * Get all containers for an organization
     */
    @Transactional(readOnly = true)
    public java.util.List<com.campuscompute.entity.Container> getOrganizationContainers(Long organizationId) {
        log.info("Fetching containers for organization {}", organizationId);
        return containerRepository.findByOrganizationIdWithDetails(organizationId);
    }

    /**
     * Get all lab faculty members in an organization along with their assigned labs
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getOrganizationFacultyWithLabs(Long organizationId) {
        List<User> facultyUsers = userRepository.findByOrganizationId(organizationId).stream()
            .filter(u -> u.getRole() == User.UserRole.FACULTY)
            .toList();

        List<com.campuscompute.entity.Lab> orgLabs = labRepository.findByOrganizationId(organizationId);
        Map<Long, List<Map<String, Object>>> labsByFaculty = new HashMap<>();
        for (com.campuscompute.entity.Lab lab : orgLabs) {
            if (lab.getFaculty() != null) {
                Map<String, Object> labSummary = new HashMap<>();
                labSummary.put("id", lab.getId());
                labSummary.put("name", lab.getName());
                labSummary.put("building", lab.getBuilding());
                labSummary.put("room", lab.getRoom());
                labsByFaculty.computeIfAbsent(lab.getFaculty().getId(), k -> new ArrayList<>()).add(labSummary);
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (User f : facultyUsers) {
            Map<String, Object> row = new HashMap<>();
            row.put("id", f.getId());
            row.put("username", f.getUsername());
            row.put("facultyId", f.getStudentId() != null ? f.getStudentId() : f.getUsername());
            row.put("email", f.getEmail());
            row.put("fullName", f.getFullName());
            row.put("department", f.getDepartment());
            row.put("approved", Boolean.TRUE.equals(f.getApproved()));
            row.put("active", Boolean.TRUE.equals(f.getActive()));
            row.put("createdAt", f.getCreatedAt());
            row.put("assignedLabs", labsByFaculty.getOrDefault(f.getId(), List.of()));
            result.add(row);
        }
        return result;
    }

    /**
     * Create a single lab faculty account in an organization
     */
    @Transactional
    public Map<String, Object> createFacultyMember(Long organizationId, String facultyId, String email,
                                                    String fullName, String department, String rawPassword) {
        Organization org = getOrganizationById(organizationId);
        String cleanEmail = email != null ? email.trim().toLowerCase() : "";
        String cleanId = facultyId != null ? facultyId.trim() : "";

        if (cleanId.isEmpty() || cleanEmail.isEmpty()) {
            throw new IllegalArgumentException("Faculty ID / username and email are required");
        }
        if (userRepository.existsByEmail(cleanEmail)) {
            throw new IllegalArgumentException("Email already exists: " + cleanEmail);
        }
        if (userRepository.existsByUsername(cleanId)) {
            throw new IllegalArgumentException("Username / Faculty ID already exists: " + cleanId);
        }

        String tempPassword = (rawPassword != null && !rawPassword.isBlank())
            ? rawPassword.trim()
            : generateTemporaryPassword();

        User faculty = new User();
        faculty.setUsername(cleanId);
        faculty.setStudentId(cleanId);
        faculty.setEmail(cleanEmail);
        faculty.setFullName((fullName != null && !fullName.isBlank()) ? fullName.trim() : cleanId);
        faculty.setDepartment(department);
        faculty.setPasswordHash(passwordEncoder.encode(tempPassword));
        faculty.setRole(User.UserRole.FACULTY);
        faculty.setUserType(User.UserType.FACULTY);
        faculty.setOrganization(org);
        faculty.setActive(true);
        faculty.setApproved(false);

        User saved = userRepository.save(faculty);
        log.info("Created lab faculty account: {} (org: {})", cleanId, organizationId);

        Map<String, Object> info = new HashMap<>();
        info.put("id", saved.getId());
        info.put("facultyId", cleanId);
        info.put("username", saved.getUsername());
        info.put("email", saved.getEmail());
        info.put("fullName", saved.getFullName());
        info.put("department", saved.getDepartment());
        info.put("temporaryPassword", tempPassword);
        return info;
    }

    /**
     * Bulk register lab faculty members from CSV (reuses StudentBulkUploadRequest row format)
     */
    @Transactional
    public Map<String, Object> bulkRegisterFaculty(Long organizationId, StudentBulkUploadRequest request) {
        List<Map<String, Object>> createdFaculty = new ArrayList<>();
        List<String> skippedReasons = new ArrayList<>();

        for (StudentBulkUploadRequest.StudentData data : request.getStudents()) {
            try {
                Map<String, Object> created = createFacultyMember(
                    organizationId,
                    data.getStudentId(),
                    data.getEmail(),
                    data.getFullName(),
                    data.getDepartment(),
                    null
                );
                createdFaculty.add(created);
            } catch (Exception e) {
                skippedReasons.add((data.getStudentId() != null ? data.getStudentId() : "row") + ": " + e.getMessage());
            }
        }

        return Map.of(
            "totalRequested", request.getStudents().size(),
            "totalCreated", createdFaculty.size(),
            "faculty", createdFaculty,
            "skipped", skippedReasons
        );
    }

    /**
     * Delete a lab faculty member and detach any labs currently assigned to them
     */
    @Transactional
    public void deleteOrganizationFaculty(Long organizationId, Long facultyId) {
        User faculty = userRepository.findById(facultyId)
            .orElseThrow(() -> new ResourceNotFoundException("Faculty", "id", facultyId));

        if (faculty.getOrganization() == null || !organizationId.equals(faculty.getOrganization().getId())) {
            throw new IllegalArgumentException("Faculty member does not belong to your organization");
        }
        if (faculty.getRole() != User.UserRole.FACULTY) {
            throw new IllegalArgumentException("Target user is not a lab faculty member");
        }

        List<com.campuscompute.entity.Lab> assignedLabs = labRepository.findByFacultyId(facultyId);
        for (com.campuscompute.entity.Lab lab : assignedLabs) {
            lab.setFaculty(null);
            labRepository.save(lab);
        }

        userRepository.delete(faculty);
        log.info("Deleted faculty {} (ID: {}), detached {} lab(s)", faculty.getUsername(), facultyId, assignedLabs.size());
    }
}
