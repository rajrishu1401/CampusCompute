package com.campuscompute.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Controller for downloading the agent installer
 */
@RestController
@RequestMapping("/api/installer")
public class InstallerController {

    private static final String INSTALLER_RELATIVE_PATH = "agent-installer/dist/CampusCompute-Agent-Installer.exe";

    @Value("${app.installer-download-url:}")
    private String installerDownloadUrl;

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
                                "1.0.0",
                                true
                        ));
            } else if (installerDownloadUrl != null && !installerDownloadUrl.isBlank()) {
                return ResponseEntity.ok()
                        .body(new InstallerInfo(
                                "CampusCompute-Agent-Installer.exe",
                                0L,
                                "1.0.0",
                                true
                        ));
            } else {
                return ResponseEntity.ok()
                        .body(new InstallerInfo(
                                "CampusCompute-Agent-Installer.exe",
                                0L,
                                "1.0.0",
                                false
                        ));
            }
        } catch (Exception e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    // DTO for installer info
    private record InstallerInfo(
            String filename,
            long size,
            String version,
            boolean available
    ) {}
}
