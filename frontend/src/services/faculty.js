import api from './api';

export const facultyService = {
  getLabs: async () => {
    const response = await api.get('/faculty/labs');
    return response.data;
  },

  getReservations: async () => {
    const response = await api.get('/faculty/reservations');
    return response.data;
  },

  createReservation: async (data) => {
    const response = await api.post('/faculty/reservations', data);
    return response.data;
  },

  deleteReservation: async (id) => {
    const response = await api.delete(`/faculty/reservations/${id}`);
    return response.data;
  },

  getContainers: async () => {
    const response = await api.get('/faculty/containers');
    return response.data;
  },

  stopContainer: async (containerId) => {
    const response = await api.post(`/faculty/containers/${containerId}/stop`);
    return response.data;
  },

  deleteContainer: async (containerId) => {
    const response = await api.delete(`/faculty/containers/${containerId}`);
    return response.data;
  },
};
