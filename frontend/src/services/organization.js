import api from './api';

export const organizationService = {
  // Get organization statistics
  getStats: async () => {
    const response = await api.get('/organizations/stats');
    return response.data;
  },

  // Get organization details
  getOrganization: async () => {
    const response = await api.get('/organizations/me');
    return response.data;
  },

  // Update organization
  updateOrganization: async (data) => {
    const response = await api.put('/organizations/me', data);
    return response.data;
  },

  // Get devices with statistics
  getDevices: async () => {
    const response = await api.get('/organizations/devices');
    return response.data;
  },

  // Delete device
  deleteDevice: async (deviceId) => {
    const response = await api.delete(`/organizations/devices/${deviceId}`);
    return response.data;
  },

  // Generate device enrollment token
  generateEnrollmentToken: async () => {
    const response = await api.post('/organizations/devices/token');
    return response.data;
  },

  // Get students with statistics
  getStudents: async () => {
    const response = await api.get('/organizations/students');
    return response.data;
  },

  // Upload students CSV
  uploadStudents: async (csvData) => {
    const response = await api.post('/organizations/students/upload', csvData);
    return response.data;
  },

  // Get all containers in organization
  getContainers: async () => {
    const response = await api.get('/organizations/containers');
    return response.data;
  },

  // Stop container in organization
  stopContainer: async (containerId) => {
    const response = await api.post(`/organizations/containers/${containerId}/stop`);
    return response.data;
  },

  // Delete container in organization
  deleteContainer: async (containerId) => {
    const response = await api.delete(`/organizations/containers/${containerId}`);
    return response.data;
  },

  // Labs management
  getLabs: async () => {
    const response = await api.get('/admin/labs');
    return response.data;
  },

  createLab: async (labData) => {
    const response = await api.post('/admin/labs', labData);
    return response.data;
  },

  deleteLab: async (labId) => {
    const response = await api.delete(`/admin/labs/${labId}`);
    return response.data;
  },

  toggleLabActive: async (labId, active) => {
    const action = active ? 'enable' : 'disable';
    const response = await api.patch(`/admin/labs/${labId}/${action}`);
    return response.data;
  },

  assignDeviceToLab: async (labId, deviceId) => {
    const response = await api.put(`/admin/labs/${labId}/devices/${deviceId}`);
    return response.data;
  },

  unassignDeviceFromLab: async (deviceId) => {
    const response = await api.delete(`/admin/labs/devices/${deviceId}`);
    return response.data;
  },

  assignFacultyToLab: async (labId, facultyId) => {
    const response = await api.put(`/admin/labs/${labId}/faculty/${facultyId}`);
    return response.data;
  },

  removeFacultyFromLab: async (labId) => {
    const response = await api.delete(`/admin/labs/${labId}/faculty`);
    return response.data;
  },

  // Lab Faculty management
  getFaculty: async () => {
    const response = await api.get('/organizations/faculty');
    return response.data;
  },

  createFaculty: async (facultyData) => {
    const response = await api.post('/organizations/faculty', facultyData);
    return response.data;
  },

  uploadFaculty: async (csvData) => {
    const response = await api.post('/organizations/faculty/upload', csvData);
    return response.data;
  },

  deleteFaculty: async (facultyId) => {
    const response = await api.delete(`/organizations/faculty/${facultyId}`);
    return response.data;
  },

  // Class reservations management
  getReservations: async (labId) => {
    const params = labId ? { labId } : {};
    const response = await api.get('/admin/reservations', { params });
    return response.data;
  },

  createReservation: async (reservationData) => {
    const response = await api.post('/admin/reservations', reservationData);
    return response.data;
  },

  deleteReservation: async (reservationId) => {
    const response = await api.delete(`/admin/reservations/${reservationId}`);
    return response.data;
  },
};
