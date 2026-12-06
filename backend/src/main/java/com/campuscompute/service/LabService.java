package com.campuscompute.service;

import com.campuscompute.entity.Device;
import com.campuscompute.entity.Lab;
import com.campuscompute.entity.Organization;
import com.campuscompute.entity.User;
import com.campuscompute.exception.ResourceNotFoundException;
import com.campuscompute.repository.DeviceRepository;
import com.campuscompute.repository.LabRepository;
import com.campuscompute.repository.OrganizationRepository;
import com.campuscompute.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Service for managing computer labs
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LabService {

    private final LabRepository labRepository;
    private final OrganizationRepository organizationRepository;
    private final DeviceRepository deviceRepository;
    private final UserRepository userRepository;

    /**
     * Create a new lab
     */
    @Transactional
    public Lab createLab(Lab lab) {
        return createLabForOrganization(lab, null);
    }

    @Transactional
    public Lab createLabForOrganization(Lab lab, Long organizationId) {
        return createLabForOrganization(lab, organizationId, null);
    }

    /**
     * Create a new lab scoped to an organization and assign its managing faculty
     */
    @Transactional
    public Lab createLabForOrganization(Lab lab, Long organizationId, Long facultyId) {
        if (organizationId != null) {
            if (labRepository.findByNameAndOrganizationId(lab.getName(), organizationId).isPresent()) {
                throw new IllegalArgumentException("Lab with name '" + lab.getName() + "' already exists in this organization");
            }
            Organization org = organizationRepository.findById(organizationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Organization", "id", organizationId));
            lab.setOrganization(org);
        } else if (labRepository.findByName(lab.getName()).isPresent()) {
            throw new IllegalArgumentException("Lab with name '" + lab.getName() + "' already exists");
        }

        if (facultyId != null) {
            User faculty = userRepository.findById(facultyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Faculty", "id", facultyId));
            if (faculty.getRole() != User.UserRole.FACULTY) {
                throw new IllegalArgumentException("Assigned user must be a lab faculty member");
            }
            if (organizationId != null && faculty.getOrganization() != null
                    && !organizationId.equals(faculty.getOrganization().getId())) {
                throw new IllegalArgumentException("Faculty does not belong to your organization");
            }
            lab.setFaculty(faculty);
        }

        if (lab.getIsActive() == null) {
            lab.setIsActive(true);
        }

        Lab createdLab = labRepository.save(lab);
        log.info("Created new lab: {} (ID: {}, org: {}, faculty: {})",
                createdLab.getName(), createdLab.getId(), organizationId, facultyId);
        return createdLab;
    }

    /**
     * Get all labs belonging to an organization
     */
    public List<Lab> getLabsByOrganization(Long organizationId) {
        return labRepository.findByOrganizationId(organizationId);
    }

    /**
     * Get lab by ID
     */
    public Lab getLabById(Long id) {
        return labRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Lab", "id", id));
    }

    /**
     * Get all labs
     */
    public List<Lab> getAllLabs() {
        return labRepository.findAll();
    }

    /**
     * Get all active labs
     */
    public List<Lab> getActiveLabs() {
        return labRepository.findByIsActiveTrue();
    }

    /**
     * Get labs by department
     */
    public List<Lab> getLabsByDepartment(String department) {
        return labRepository.findByDepartment(department);
    }

    /**
     * Update lab
     */
    @Transactional
    public Lab updateLab(Long id, Lab labUpdate) {
        Lab lab = getLabById(id);

        if (labUpdate.getName() != null) {
            lab.setName(labUpdate.getName());
        }
        if (labUpdate.getBuilding() != null) {
            lab.setBuilding(labUpdate.getBuilding());
        }
        if (labUpdate.getRoom() != null) {
            lab.setRoom(labUpdate.getRoom());
        }
        if (labUpdate.getDepartment() != null) {
            lab.setDepartment(labUpdate.getDepartment());
        }
        if (labUpdate.getDescription() != null) {
            lab.setDescription(labUpdate.getDescription());
        }
        if (labUpdate.getCapacity() != null) {
            lab.setCapacity(labUpdate.getCapacity());
        }
        if (labUpdate.getIsActive() != null) {
            lab.setIsActive(labUpdate.getIsActive());
        }

        Lab updated = labRepository.save(lab);
        log.info("Updated lab: {} (ID: {})", updated.getName(), updated.getId());
        return updated;
    }

    /**
     * Delete lab
     */
    @Transactional
    public void deleteLab(Long id) {
        Lab lab = getLabById(id);

        // Detach all assigned devices from this lab (devices remain active in the pool as Unassigned)
        List<Device> assignedDevices = deviceRepository.findByLabId(id);
        for (Device device : assignedDevices) {
            device.setLab(null);
            device.setLabName("Unassigned");
            deviceRepository.save(device);
        }

        lab.setFaculty(null);
        labRepository.delete(lab);
        log.info("Deleted lab: {} (ID: {}), detached {} device(s)", lab.getName(), id, assignedDevices.size());
    }

    /**
     * Remove a device from its assigned lab
     */
    @Transactional
    public Device unassignDeviceFromLab(Long deviceId, Long organizationId) {
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device", "id", deviceId));

        if (organizationId != null && device.getOrganization() != null
                && !organizationId.equals(device.getOrganization().getId())) {
            throw new IllegalArgumentException("Device does not belong to your organization");
        }

        device.setLab(null);
        device.setLabName("Unassigned");
        Device saved = deviceRepository.save(device);
        log.info("Removed device {} (ID: {}) from its lab", device.getHostname(), deviceId);
        return saved;
    }

    /**
     * Assign or remove a lab faculty manager for a lab
     */
    @Transactional
    public Lab assignFacultyToLab(Long labId, Long facultyId, Long organizationId) {
        Lab lab = getLabById(labId);
        if (organizationId != null && lab.getOrganization() != null
                && !organizationId.equals(lab.getOrganization().getId())) {
            throw new IllegalArgumentException("Lab does not belong to your organization");
        }

        if (facultyId == null) {
            lab.setFaculty(null);
            Lab saved = labRepository.save(lab);
            log.info("Unassigned faculty from lab {} (ID: {})", lab.getName(), labId);
            return saved;
        }

        User faculty = userRepository.findById(facultyId)
                .orElseThrow(() -> new ResourceNotFoundException("Faculty", "id", facultyId));
        if (faculty.getRole() != User.UserRole.FACULTY) {
            throw new IllegalArgumentException("User is not a lab faculty member");
        }
        if (organizationId != null && faculty.getOrganization() != null
                && !organizationId.equals(faculty.getOrganization().getId())) {
            throw new IllegalArgumentException("Faculty does not belong to your organization");
        }

        lab.setFaculty(faculty);
        Lab saved = labRepository.save(lab);
        log.info("Assigned faculty {} (ID: {}) to lab {} (ID: {})", faculty.getUsername(), facultyId, lab.getName(), labId);
        return saved;
    }

    /**
     * Assign a device to a lab
     */
    @Transactional
    public Device assignDeviceToLab(Long labId, Long deviceId, Long organizationId) {
        Lab lab = getLabById(labId);
        Device device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new ResourceNotFoundException("Device", "id", deviceId));

        if (organizationId != null) {
            if (lab.getOrganization() != null && !organizationId.equals(lab.getOrganization().getId())) {
                throw new IllegalArgumentException("Lab does not belong to your organization");
            }
            if (device.getOrganization() != null && !organizationId.equals(device.getOrganization().getId())) {
                throw new IllegalArgumentException("Device does not belong to your organization");
            }
        }

        device.setLab(lab);
        device.setLabName(lab.getName());
        Device saved = deviceRepository.save(device);
        log.info("Assigned device {} (ID: {}) to lab {} (ID: {})",
                device.getHostname(), deviceId, lab.getName(), labId);
        return saved;
    }

    /**
     * Disable lab
     */
    @Transactional
    public Lab disableLab(Long id) {
        Lab lab = getLabById(id);
        lab.setIsActive(false);
        Lab updated = labRepository.save(lab);
        log.info("Disabled lab: {} (ID: {})", lab.getName(), id);
        return updated;
    }

    /**
     * Enable lab
     */
    @Transactional
    public Lab enableLab(Long id) {
        Lab lab = getLabById(id);
        lab.setIsActive(true);
        Lab updated = labRepository.save(lab);
        log.info("Enabled lab: {} (ID: {})", lab.getName(), id);
        return updated;
    }

    /**
     * Get active device count for lab
     */
    public long getActiveDeviceCount(Long labId) {
        return labRepository.countActiveDevices(labId);
    }

    /**
     * Find labs with available resources
     */
    public List<Lab> findLabsWithAvailableResources(int cpuCores, long ramBytes) {
        return labRepository.findLabsWithAvailableResources(cpuCores, ramBytes);
    }
}
