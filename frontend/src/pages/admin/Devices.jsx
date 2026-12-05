import { useState, useEffect } from 'react';
import {
  Box,
  Typography,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Chip,
  CircularProgress,
  Alert,
  Button,
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  TextField,
  IconButton,
  Tooltip,
} from '@mui/material';
import { Add, ContentCopy, Download, Delete } from '@mui/icons-material';
import AdminLayout from '../../components/AdminLayout';
import { organizationService } from '../../services/organization';

function Devices() {
  const [devices, setDevices] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [tokenDialog, setTokenDialog] = useState(false);
  const [enrollmentToken, setEnrollmentToken] = useState('');
  const [deleteDialog, setDeleteDialog] = useState(false);
  const [deviceToDelete, setDeviceToDelete] = useState(null);
  const [deleting, setDeleting] = useState(false);
  const [success, setSuccess] = useState('');

  useEffect(() => {
    fetchDevices();
    const interval = setInterval(fetchDevices, 15000);
    return () => clearInterval(interval);
  }, []);

  const fetchDevices = async () => {
    try {
      const response = await organizationService.getDevices();
      if (response.success) {
        setDevices(response.data);
      } else {
        setError('Failed to load devices');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load devices');
    } finally {
      setLoading(false);
    }
  };

  const handleGenerateToken = async () => {
    try {
      const response = await organizationService.generateEnrollmentToken();
      if (response.success) {
        // Response.data is EnrollmentTokenResponse object with token, installScript, etc.
        setEnrollmentToken(response.data);
        setTokenDialog(true);
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to generate token');
    }
  };

  const handleDeleteClick = (device) => {
    setDeviceToDelete(device);
    setDeleteDialog(true);
    setError('');
    setSuccess('');
  };

  const handleConfirmDelete = async () => {
    if (!deviceToDelete) return;
    setDeleting(true);
    setError('');
    setSuccess('');
    try {
      const response = await organizationService.deleteDevice(deviceToDelete.id);
      if (response.success) {
        setSuccess(`Device "${deviceToDelete.hostname}" was removed successfully.`);
        setDeleteDialog(false);
        setDeviceToDelete(null);
        fetchDevices();
      } else {
        setError(response.message || 'Failed to delete device');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete device');
    } finally {
      setDeleting(false);
    }
  };

  const handleCopyToken = () => {
    const tokenString = typeof enrollmentToken === 'string' 
      ? enrollmentToken 
      : enrollmentToken.token;
    navigator.clipboard.writeText(tokenString);
  };

  const handleCopyInstallScript = () => {
    if (enrollmentToken.installScript) {
      navigator.clipboard.writeText(enrollmentToken.installScript);
    }
  };

  const handleDownloadInstaller = () => {
    // Download the installer from backend
    const apiOrigin = import.meta.env.VITE_API_URL?.replace(/\/+$/, '') || '';
    const downloadUrl = `${apiOrigin}/api/installer/download`;
    const link = document.createElement('a');
    link.href = downloadUrl;
    link.download = 'CampusCompute-Agent-Installer.exe';
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
  };

  const getStatusColor = (status) => {
    const colors = {
      ONLINE: 'success',
      OFFLINE: 'error',
      BUSY: 'warning',
      MAINTENANCE: 'default',
    };
    return colors[status] || 'default';
  };

  if (loading) {
    return (
      <AdminLayout>
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
          <CircularProgress />
        </Box>
      </AdminLayout>
    );
  }

  return (
    <AdminLayout>
      <Box sx={{ 
        display: 'flex', 
        justifyContent: 'space-between', 
        alignItems: 'flex-start',
        mb: 3,
        flexWrap: 'wrap',
        gap: 2
      }}>
        <Box sx={{ flex: 1, minWidth: '250px' }}>
          <Typography variant="h4" gutterBottom fontWeight="bold">
            Devices
          </Typography>
          <Typography variant="body1" color="text.secondary">
            Manage your organization's devices
          </Typography>
        </Box>
        <Box sx={{ 
          display: 'flex', 
          gap: 2,
          flexShrink: 0,
          flexWrap: 'wrap'
        }}>
          <Button
            variant="outlined"
            startIcon={<Download />}
            onClick={handleDownloadInstaller}
            sx={{ whiteSpace: 'nowrap' }}
          >
            Download Installer
          </Button>
          <Button
            variant="contained"
            startIcon={<Add />}
            onClick={handleGenerateToken}
            sx={{ whiteSpace: 'nowrap' }}
          >
            Add Device
          </Button>
        </Box>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setSuccess('')}>{success}</Alert>}

      <TableContainer component={Paper}>
        <Table>
          <TableHead>
            <TableRow>
              <TableCell><strong>Hostname</strong></TableCell>
              <TableCell><strong>Status</strong></TableCell>
              <TableCell><strong>CPU</strong></TableCell>
              <TableCell><strong>RAM</strong></TableCell>
              <TableCell><strong>Disk</strong></TableCell>
              <TableCell><strong>Containers</strong></TableCell>
              <TableCell><strong>Last Heartbeat</strong></TableCell>
              <TableCell align="center"><strong>Actions</strong></TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {devices.length === 0 ? (
              <TableRow>
                <TableCell colSpan={8} align="center">
                  <Typography variant="body2" color="text.secondary">
                    No devices found. Click "Add Device" to get started.
                  </Typography>
                </TableCell>
              </TableRow>
            ) : (
              devices.map((device) => {
                const totalRam = device.totalRamBytes 
                  ? (device.totalRamBytes / (1024 * 1024 * 1024)).toFixed(1) 
                  : (device.totalRamGb != null ? `${device.totalRamGb}` : '-');
                const availRam = device.availableRamBytes 
                  ? (device.availableRamBytes / (1024 * 1024 * 1024)).toFixed(1) 
                  : (device.availableRamGb != null ? `${device.availableRamGb}` : '-');
                const diskUsage = device.totalDiskBytes && device.totalDiskBytes > 0
                  ? (((device.usedDiskBytes || 0) / device.totalDiskBytes) * 100).toFixed(1)
                  : (device.diskUsagePercent != null ? device.diskUsagePercent.toFixed(1) : '0.0');

                return (
                  <TableRow key={device.id} hover>
                    <TableCell sx={{ fontWeight: 'medium' }}>{device.hostname}</TableCell>
                    <TableCell>
                      <Chip
                        label={device.status}
                        color={getStatusColor(device.status)}
                        size="small"
                      />
                    </TableCell>
                    <TableCell>
                      {device.availableCpuCores != null ? device.availableCpuCores : device.totalCpuCores}/{device.totalCpuCores} cores
                    </TableCell>
                    <TableCell>
                      {availRam}/{totalRam} GB
                    </TableCell>
                    <TableCell>
                      {diskUsage}%
                    </TableCell>
                    <TableCell>{device.activeContainers != null ? device.activeContainers : 0}</TableCell>
                    <TableCell>
                      {device.lastHeartbeat
                        ? new Date(device.lastHeartbeat).toLocaleString()
                        : 'Never'}
                    </TableCell>
                    <TableCell align="center">
                      <Tooltip title="Delete Machine">
                        <IconButton
                          color="error"
                          size="small"
                          onClick={() => handleDeleteClick(device)}
                          disabled={deleting && deviceToDelete?.id === device.id}
                        >
                          <Delete fontSize="small" />
                        </IconButton>
                      </Tooltip>
                    </TableCell>
                  </TableRow>
                );
              })
            )}
          </TableBody>
        </Table>
      </TableContainer>

      {/* Enrollment Token Dialog */}
      <Dialog open={tokenDialog} onClose={() => setTokenDialog(false)} maxWidth="md" fullWidth>
        <DialogTitle>Device Enrollment Token</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Use this token to enroll a new device. Copy the token and configure your agent.
          </Typography>
          
          <Typography variant="subtitle2" sx={{ mb: 1, mt: 2 }}>
            Enrollment Token:
          </Typography>
          <TextField
            fullWidth
            multiline
            rows={2}
            value={typeof enrollmentToken === 'string' ? enrollmentToken : enrollmentToken?.token || ''}
            InputProps={{
              readOnly: true,
            }}
            sx={{ mb: 2 }}
          />
          <Button 
            variant="outlined" 
            startIcon={<ContentCopy />}
            onClick={handleCopyToken}
            sx={{ mb: 3 }}
          >
            Copy Token
          </Button>

          {enrollmentToken?.installScript && (
            <>
              <Typography variant="subtitle2" sx={{ mb: 1, mt: 2 }}>
                Quick Setup (Copy and run on device):
              </Typography>
              <TextField
                fullWidth
                multiline
                rows={4}
                value={enrollmentToken.installScript}
                InputProps={{
                  readOnly: true,
                  sx: { fontFamily: 'monospace', fontSize: '0.875rem' }
                }}
                sx={{ mb: 2 }}
              />
              <Button 
                variant="outlined" 
                startIcon={<ContentCopy />}
                onClick={handleCopyInstallScript}
              >
                Copy Install Script
              </Button>
            </>
          )}

          <Alert severity="warning" sx={{ mt: 3 }}>
            This token will expire on {enrollmentToken?.expiresAt 
              ? new Date(enrollmentToken.expiresAt).toLocaleString()
              : '10 minutes'
            } and can only be used once.
          </Alert>

          <Alert severity="info" sx={{ mt: 2 }}>
            <Typography variant="subtitle2" gutterBottom>
              💡 Recommended: Use Windows Installer
            </Typography>
            <Typography variant="body2">
              Click the "Download Installer" button on the Devices page to get our Windows installer. 
              Just run the installer, paste this token when prompted, and the agent will be set up automatically!
            </Typography>
          </Alert>

          <Box sx={{ mt: 3, p: 2, bgcolor: 'grey.50', borderRadius: 1 }}>
            <Typography variant="subtitle2" gutterBottom>
              Manual Configuration (Advanced):
            </Typography>
            <Typography variant="body2" component="pre" sx={{ fontFamily: 'monospace', fontSize: '0.75rem', whiteSpace: 'pre-wrap' }}>
{`1. Edit agent/config.yaml:
   broker:
     url: "${(enrollmentToken?.backendUrl || 'ws://localhost:8081').replace(/^http/, 'ws').replace(/\/+$/, '')}/ws/agent"
     enrollment_token: "${typeof enrollmentToken === 'string' ? enrollmentToken : enrollmentToken?.token || ''}"
     organization_id: ${enrollmentToken?.organizationId || ''}

2. Start agent:
   python src/main.py`}
            </Typography>
          </Box>
        </DialogContent>
        <DialogActions>
          <Button onClick={handleDownloadInstaller} startIcon={<Download />} variant="outlined">
            Download Installer
          </Button>
          <Button onClick={() => setTokenDialog(false)}>Close</Button>
        </DialogActions>
      </Dialog>

      {/* Delete Confirmation Dialog */}
      <Dialog
        open={deleteDialog}
        onClose={() => !deleting && setDeleteDialog(false)}
        maxWidth="xs"
        fullWidth
      >
        <DialogTitle sx={{ fontWeight: 'bold', color: 'error.main' }}>
          Delete Device
        </DialogTitle>
        <DialogContent>
          <Typography variant="body1" sx={{ mb: 1 }}>
            Are you sure you want to remove <strong>{deviceToDelete?.hostname}</strong> from your organization?
          </Typography>
          <Typography variant="body2" color="text.secondary">
            This will permanently remove the device from the compute pool and delete all of its containers from both the device and database.
          </Typography>
          {deviceToDelete?.activeContainers > 0 && (
            <Alert severity="warning" sx={{ mt: 2 }}>
              This machine currently has {deviceToDelete.activeContainers} active container(s). 
              Removing this device will force-stop and permanently delete them from the device and database.
            </Alert>
          )}
        </DialogContent>
        <DialogActions sx={{ p: 2, pt: 0 }}>
          <Button onClick={() => setDeleteDialog(false)} disabled={deleting}>
            Cancel
          </Button>
          <Button
            onClick={handleConfirmDelete}
            color="error"
            variant="contained"
            disabled={deleting}
            startIcon={deleting ? <CircularProgress size={18} color="inherit" /> : <Delete />}
          >
            {deleting ? 'Deleting...' : 'Delete Device'}
          </Button>
        </DialogActions>
      </Dialog>
    </AdminLayout>
  );
}

export default Devices;
