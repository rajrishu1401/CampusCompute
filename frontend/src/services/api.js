import axios from 'axios';

const rawApiUrl = import.meta.env.VITE_API_URL?.replace(/\/+$/, '');
export const API_ORIGIN = rawApiUrl || '';

const api = axios.create({
  baseURL: rawApiUrl ? `${rawApiUrl}/api` : '/api',
  headers: {
    'Content-Type': 'application/json',
  },
});

// Request interceptor to add JWT token
api.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('token');
    if (token) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => {
    return Promise.reject(error);
  }
);

// Response interceptor for error handling
api.interceptors.response.use(
  (response) => response,
  (error) => {
    const requestUrl = error.config?.url || '';
    const isAuthRequest =
      requestUrl.includes('/auth/login') ||
      requestUrl.includes('/auth/first-login') ||
      requestUrl.includes('/organizations/register');
    const isAuthPage = ['/login', '/register', '/first-time-setup'].includes(
      window.location.pathname
    );

    if (error.response?.status === 401 && !isAuthRequest) {
      // Unauthorized on protected route - clear token and redirect to login
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      if (!isAuthPage) {
        window.location.href = '/login';
      }
    }
    return Promise.reject(error);
  }
);

export default api;
