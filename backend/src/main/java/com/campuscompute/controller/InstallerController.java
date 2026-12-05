package com.campuscompute.controller;

import com.campuscompute.entity.Device;
import com.campuscompute.entity.EnrollmentToken;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.EnrollmentTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Controller for downloading the agent installer and validating agent enrollment state
 */
@RestController
@RequestMapping("/api/installer")
@RequiredArgsConstructor
public class InstallerController {

    private static final String INSTALLER_RELATIVE_PATH = "agent-installer/dist/CampusCompute-Agent-Installer.exe";

    private final DeviceRepository deviceRepository;
    private final EnrollmentTokenRepository enrollmentTokenRepository;

    @Value("${app.installer-download-url:}")
    private String installerDownloadUrl;

    @Value("${app.agent-latest-version:1.1.0}")
    private String agentLatestVersion;

    @Value("${app.agent-bundle-url:https://github.com/rajrishu1401/CampusCompute/archive/refs/heads/main.zip}")
    private String agentBundleUrl;

    private Path getInstallerPath() {
        Path userDir = Paths.get(System.getProperty("user.dir"));
        // 1. Check relative to user.dir directly
        Path p1 = userDir.resolve(INSTALLER_RELATIVE_PATH).normalize();
        if (java.nio.file.Files.exists(p1)) {
            return p1;
        }
        // 2. Check relative to parent directory (when user.dir is backend/)
        if (userDir.getParent() != null) {
            Path p2 = userDir.getParent().resolve(INSTALLER_RELATIVE_PATH).normalize();
            if (java.nio.file.Files.exists(p2)) {
                return p2;
            }
        }
        return p1;
    }

    @GetMapping("/download")
    public ResponseEntity<Resource> downloadInstaller() {
        try {
            Path filePath = getInstallerPath();
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists() && resource.isReadable()) {
                return ResponseEntity.ok()
                        .contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header(HttpHeaders.CONTENT_DISPOSITION, 
                                "attachment; filename=\"CampusCompute-Agent-Installer.exe\"")
                        .body(resource);
            } else if (installerDownloadUrl != null && !installerDownloadUrl.isBlank()) {
                return ResponseEntity.status(HttpStatus.FOUND)
                        .location(URI.create(installerDownloadUrl.trim()))
                        .build();
            } else {
                return ResponseEntity.notFound().build();
            }
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/info")
    public ResponseEntity<?> getInstallerInfo() {
        try {
            Path filePath = getInstallerPath();
            Resource resource = new UrlResource(filePath.toUri());

            if (resource.exists()) {
                return ResponseEntity.ok()
                        .body(new InstallerInfo(
                                "CampusCompute-Agent-Installer.exe",
                                resource.contentLength(),
                                agentLatestVersion,
                                true
                        ));
            } else if (installerDownloadUrl != null && !installerDownloadUrl.isBlank()) {
                return ResponseEntity.ok()
                        .body(new InstallerInfo(
                                "CampusCompute-Agent-Installer.exe",
                                0L,
                                agentLatestVersion,
                                true
                        ));
            } else {
                return ResponseEntity.ok()
                        .body(new InstallerInfo(
                                "CampusCompute-Agent-Installer.exe",
                                0L,
                                agentLatestVersion,
                                false
                        ));
            }
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/agent-version")
    public ResponseEntity<AgentVersionInfo> getAgentVersion() {
        return ResponseEntity.ok(new AgentVersionInfo(
                agentLatestVersion,
                agentBundleUrl,
                installerDownloadUrl != null ? installerDownloadUrl : "",
                true
        ));
    }

    @GetMapping("/validate-agent")
    public ResponseEntity<AgentValidationResponse> validateAgent(
            @RequestParam(required = false, defaultValue = "") String deviceId,
            @RequestParam(required = false, defaultValue = "") String enrollmentToken,
            @RequestParam(required = false, defaultValue = "") String deviceSecret
    ) {
        String cleanDeviceId = deviceId != null ? deviceId.trim() : "";
        String cleanToken = enrollmentToken != null ? enrollmentToken.trim() : "";
        String cleanSecret = deviceSecret != null ? deviceSecret.trim() : "";

        Optional<Device> deviceOpt = !cleanDeviceId.isEmpty()
                ? deviceRepository.findByDeviceId(cleanDeviceId)
                : Optional.empty();

        boolean deviceExists = deviceOpt.isPresent();
        Long organizationId = deviceOpt.map(d -> d.getOrganization() != null ? d.getOrganization().getId() : null).orElse(null);
        String labName = deviceOpt.map(Device::getLabName).orElse(null);

        boolean secretMatches = deviceOpt
                .map(d -> d.getDeviceSecret() == null || d.getDeviceSecret().isBlank() || d.getDeviceSecret().equals(cleanSecret))
                .orElse(false);

        boolean tokenValid = false;
        String reason = "No token provided";

        if (!cleanToken.isEmpty()) {
            Optional<EnrollmentToken> tokenOpt = enrollmentTokenRepository.findByTokenWithDetails(cleanToken);
            if (tokenOpt.isPresent()) {
                EnrollmentToken t = tokenOpt.get();
                if (Boolean.TRUE.equals(t.getRevoked())) {
                    reason = "Enrollment token has been revoked";
                } else if (t.getExpiresAt().isBefore(LocalDateTime.now())) {
                    reason = "Enrollment token has expired (valid for 10 minutes)";
                } else if (Boolean.TRUE.equals(t.getUsed())) {
                    reason = "Enrollment token has already been used";
                } else {
                    tokenValid = true;
                    organizationId = t.getOrganization() != null ? t.getOrganization().getId() : organizationId;
                    reason = "Valid enrollment token";
                }
            } else {
                reason = "Invalid or discarded enrollment token";
            }
        } else if (deviceExists && secretMatches) {
            reason = "Device authenticated with existing credentials";
        } else if (deviceExists) {
            reason = "Existing device credentials mismatch or revoked";
        }

        boolean canReuseExisting = deviceExists && secretMatches;

        return ResponseEntity.ok(new AgentValidationResponse(
                deviceExists,
                tokenValid,
                canReuseExisting,
                organizationId,
                labName,
                reason
        ));
    }

    // DTO for installer info
    private record InstallerInfo(
            String filename,
            long size,
            String version,
            boolean available
    ) {}

    private record AgentVersionInfo(
            String version,
            String bundleUrl,
            String installerUrl,
            boolean mandatory
    ) {}

    private record AgentValidationResponse(
            boolean deviceExists,
            boolean tokenValid,
            boolean canReuseExisting,
            Long organizationId,
            String labName,
            String reason
    ) {}
}
