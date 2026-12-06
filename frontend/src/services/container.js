import api from './api';

export const containerService = {
  // Create container
  createContainer: async (containerData) => {
    const response = await api.post('/containers', containerData);
    return response.data;
  },

  // Get user's containers
  getContainers: async () => {
    const response = await api.get('/containers');
    return response.data;
  },

  // Get container by ID
  getContainer: async (id) => {
    const response = await api.get(`/containers/${id}`);
    return response.data;
  },

  // Stop container
  stopContainer: async (id) => {
    const response = await api.post(`/containers/${id}/stop`);
    return response.data;
  },

  // Restart container
  restartContainer: async (id) => {
    const response = await api.post(`/containers/${id}/restart`);
    return response.data;
  },

  // Delete container
  deleteContainer: async (id) => {
    const response = await api.delete(`/containers/${id}`);
    return response.data;
  },

  // Open public HTTPS quick tunnel for a container port
  exposePort: async (id, port) => {
    const response = await api.post(`/containers/${id}/expose/${port}`);
    return response.data;
  },

  // Close public HTTPS quick tunnel for a container port
  closeExposedPort: async (id, port) => {
    const response = await api.delete(`/containers/${id}/expose/${port}`);
    return response.data;
  },

  // Get live cluster 48h timeline resource & duration availability
  getAvailability: async () => {
    const response = await api.get('/containers/availability');
    return response.data;
  },

  // Find earliest feasible "From -> To" slots for a specific requirement
  checkAvailability: async ({ cpuCores, ramGb, diskGb, durationMs }) => {
    const response = await api.get('/containers/availability/check', {
      params: { cpuCores, ramGb, diskGb, durationMs },
    });
    return response.data;
  },
};
