import { useState, useEffect } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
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
  Grid,
  IconButton,
  Divider,
  Link as MuiLink,
  MenuItem,
} from '@mui/material';
import { Add, PlayArrow, Stop, Delete, Terminal, Public, Download, ContentCopy, OpenInNew, Close } from '@mui/icons-material';
import StudentLayout from '../../components/StudentLayout';
import { containerService } from '../../services/container';
import { API_ORIGIN } from '../../services/api';
import { buildTcpBridgeScript } from '../../utils/tunnelClient';

const GB_BYTES = 1024 * 1024 * 1024;

const CONTAINER_PRESETS = [
  {
    label: 'Ubuntu Shell',
    image: 'ubuntu:latest',
    cpuCores: 1,
    ramGb: 1,
    diskGb: 10,
    portsText: '',
    command: '',
    envText: '',
  },
  {
    label: 'Nginx Web',
    image: 'nginx:alpine',
    cpuCores: 1,
    ramGb: 1,
    diskGb: 10,
    portsText: '80',
    command: '',
    envText: '',
  },
  {
    label: 'Python HTTP',
    image: 'python:3.11-slim',
    cpuCores: 1,
    ramGb: 2,
    diskGb: 15,
    portsText: '8000',
    command: 'python -m http.server 8000',
    envText: '',
  },
  {
    label: 'PostgreSQL DB',
    image: 'postgres:16-alpine',
    cpuCores: 2,
    ramGb: 2,
    diskGb: 20,
    portsText: '5432',
    command: '',
    envText: 'POSTGRES_PASSWORD=campuspass\nPOSTGRES_DB=appdb',
  },
  {
    label: 'Node.js App',
    image: 'node:20-alpine',
    cpuCores: 2,
    ramGb: 2,
    diskGb: 15,
    portsText: '3000',
    command: 'node -e "require(\'http\').createServer((q,s)=>s.end(\'Hello CampusCompute\')).listen(3000)"',
    envText: 'NODE_ENV=development',
  },
];

const DURATION_OPTIONS = [
  { label: '30 minutes', ms: 30 * 60 * 1000 },
  { label: '1 hour', ms: 60 * 60 * 1000 },
  { label: '2 hours', ms: 2 * 60 * 60 * 1000 },
  { label: '4 hours (Default)', ms: 4 * 60 * 60 * 1000 },
  { label: '6 hours', ms: 6 * 60 * 60 * 1000 },
  { label: '8 hours', ms: 8 * 60 * 60 * 1000 },
  { label: '12 hours', ms: 12 * 60 * 60 * 1000 },
  { label: '24 hours', ms: 24 * 60 * 60 * 1000 },
];

function Containers() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const [containers, setContainers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const [createDialog, setCreateDialog] = useState(false);
  const [createError, setCreateError] = useState('');
  const [customMinutesMode, setCustomMinutesMode] = useState(false);
  const [creating, setCreating] = useState(false);
  const [actionLoading, setActionLoading] = useState(null); // Track which container is being acted upon
  const [newContainer, setNewContainer] = useState({
    image: 'ubuntu:latest',
    cpuCores: 1,
    ramBytes: 1 * 1024 * 1024 * 1024, // 1GB in bytes
    diskBytes: 10 * 1024 * 1024 * 1024, // 10GB in bytes
    lifetimeMs: 4 * 60 * 60 * 1000, // 4 hours in milliseconds
    portsText: '',
    command: '',
    envText: '',
  });
  const [accessContainerId, setAccessContainerId] = useState(null);
  const [targetPort, setTargetPort] = useState('80');
  const [exposing, setExposing] = useState(false);
  const [accessError, setAccessError] = useState('');

  useEffect(() => {
    const durationParam = Number(searchParams.get('durationMs'));
    const cpuParam = Number(searchParams.get('cpu'));
    const ramGbParam = Number(searchParams.get('ramGb'));
    const diskGbParam = Number(searchParams.get('diskGb'));

    if ((durationParam && durationParam >= 300000) || cpuParam >= 1 || ramGbParam >= 1 || diskGbParam >= 10) {
      if (durationParam && durationParam >= 300000) {
        const matchesPreset = DURATION_OPTIONS.some((opt) => opt.ms === durationParam);
        setCustomMinutesMode(!matchesPreset);
      }
      setNewContainer((prev) => ({
        ...prev,
        ...(durationParam && durationParam >= 300000 ? { lifetimeMs: durationParam } : {}),
        ...(cpuParam >= 1 ? { cpuCores: Math.min(8, Math.max(1, cpuParam)) } : {}),
        ...(ramGbParam >= 1 ? { ramBytes: Math.min(16, Math.max(1, Math.round(ramGbParam))) * GB_BYTES } : {}),
        ...(diskGbParam >= 10 ? { diskBytes: Math.min(100, Math.max(10, Math.round(diskGbParam))) * GB_BYTES } : {}),
      }));
      setCreateError('');
      setCreateDialog(true);
      setSearchParams({}, { replace: true });
    }
  }, [searchParams, setSearchParams]);

  useEffect(() => {
    fetchContainers();
    const interval = setInterval(() => fetchContainers(false), 15000);
    return () => clearInterval(interval);
  }, []);

  const fetchContainers = async (showLoading = true) => {
    if (showLoading) {
      setLoading(true);
    }
    console.log('fetchContainers called, showLoading:', showLoading);
    try {
      const response = await containerService.getContainers();
      console.log('fetchContainers response:', response);
      if (response.success) {
        console.log('Setting containers:', response.data);
        setContainers(response.data);
        setError(''); // Clear any previous errors
      } else {
        setError('Failed to load containers');
      }
    } catch (err) {
      console.error('fetchContainers error:', err);
      setError(err.response?.data?.message || 'Failed to load containers');
    } finally {
      if (showLoading) {
        setLoading(false);
      }
    }
  };

  const parseJsonMap = (raw) => {
    if (!raw) return {};
    try {
      const parsed = JSON.parse(raw);
      return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
      return {};
    }
  };

  const handleOpenAccessDialog = (container) => {
    const portMappings = parseJsonMap(container.portMappingsJson);
    const firstPort = Object.keys(portMappings)[0] || (container.exposedPortsCsv || '').split(',')[0]?.trim() || '80';
    setTargetPort(firstPort);
    setAccessError('');
    setAccessContainerId(container.id);
  };

  const handleExposeWebPort = async () => {
    const portNum = parseInt(targetPort, 10);
    if (!portNum || portNum < 1 || portNum > 65535) {
      setAccessError('Enter a valid port between 1 and 65535');
      return;
    }
    setExposing(true);
    setAccessError('');
    try {
      const res = await containerService.exposePort(accessContainerId, portNum);
      if (res.success) {
        await fetchContainers(false);
      } else {
        setAccessError(res.message || 'Failed to expose port');
      }
    } catch (err) {
      setAccessError(err.response?.data?.message || 'Failed to open public tunnel');
    } finally {
      setExposing(false);
    }
  };

  const handleCloseWebTunnel = async (port) => {
    setAccessError('');
    try {
      await containerService.closeExposedPort(accessContainerId, port);
      await fetchContainers(false);
    } catch (err) {
      setAccessError(err.response?.data?.message || 'Failed to close tunnel');
    }
  };

  const handleDownloadTcpBridge = (container, port) => {
    const portNum = parseInt(port, 10);
    if (!portNum || portNum < 1 || portNum > 65535) {
      setAccessError('Enter a valid port between 1 and 65535');
      return;
    }
    const token = localStorage.getItem('token') || '';
    const origin = API_ORIGIN || window.location.origin;
    const wsOrigin = origin.replace(/^http/i, 'ws').replace(/\/+$/, '');
    const wsUrl = `${wsOrigin}/ws/tunnel/${container.id}/${portNum}?token=${encodeURIComponent(token)}`;
    const script = buildTcpBridgeScript({
      wsUrl,
      remotePort: portNum,
      localPort: portNum,
      containerName: container.containerName,
    });
    const blob = new Blob([script], { type: 'text/x-python' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `cc_tunnel_${portNum}.py`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  };

  const handleCreateContainer = async () => {
    setCreating(true);
    setCreateError('');
    setError('');
    setSuccess('');
    try {
      const ports = (newContainer.portsText || '')
        .split(/[,\s]+/)
        .map((p) => parseInt(p.trim(), 10))
        .filter((p) => !Number.isNaN(p) && p >= 1 && p <= 65535);

      const environment = {};
      (newContainer.envText || '')
        .split('\n')
        .map((line) => line.trim())
        .filter((line) => line && line.includes('='))
        .forEach((line) => {
          const idx = line.indexOf('=');
          const k = line.slice(0, idx).trim();
          const v = line.slice(idx + 1).trim();
          if (k) environment[k] = v;
        });

      const payload = {
        image: newContainer.image,
        cpuCores: newContainer.cpuCores,
        ramBytes: newContainer.ramBytes,
        diskBytes: newContainer.diskBytes,
        lifetimeMs: newContainer.lifetimeMs,
        ...(ports.length > 0 ? { ports } : {}),
        ...(Object.keys(environment).length > 0 ? { environment } : {}),
        ...(newContainer.command?.trim() ? { command: newContainer.command.trim() } : {}),
      };

      const response = await containerService.createContainer(payload);
      if (response.success) {
        setCreateDialog(false);
        setCreateError('');
        setCustomMinutesMode(false);
        setSuccess('Container created successfully');
        setNewContainer({
          image: 'ubuntu:latest',
          cpuCores: 1,
          ramBytes: 1 * 1024 * 1024 * 1024,
          diskBytes: 10 * 1024 * 1024 * 1024,
          lifetimeMs: 4 * 60 * 60 * 1000,
          portsText: '',
          command: '',
          envText: '',
        });
        fetchContainers(false);
      } else {
        setCreateError(response.message || 'Failed to create container');
      }
    } catch (err) {
      setCreateError(err.response?.data?.message || 'Failed to create container');
    } finally {
      setCreating(false);
    }
  };

  const handleStopContainer = async (id) => {
    setError('');
    setSuccess('');
    setActionLoading(id);
    
    try {
      console.log('Stopping container:', id);
      const response = await containerService.stopContainer(id);
      console.log('Stop response:', response);
      
      if (response.success) {
        setSuccess('Container is stopping...');
        console.log('Fetching updated containers...');
        // Fetch immediately to show STOPPING status
        await fetchContainers(false);
        console.log('Containers updated');
        
        // Poll for final status after agent processes
        setTimeout(async () => {
          console.log('Checking final stop status...');
          await fetchContainers(false);
          setSuccess('Container stopped successfully');
        }, 10000);
      } else {
        setError(response.message || 'Failed to stop container');
      }
    } catch (err) {
      console.error('Stop error:', err);
      setError(err.response?.data?.message || err.message || 'Failed to stop container');
    } finally {
      setActionLoading(null);
    }
  };

  const handleRestartContainer = async (id) => {
    setError('');
    setSuccess('');
    setActionLoading(id);
    
    try {
      console.log('Restarting container:', id);
      const response = await containerService.restartContainer(id);
      console.log('Restart response:', response);
      
      if (response.success) {
        setSuccess('Container is starting...');
        console.log('Fetching updated containers...');
        // Fetch immediately to show RESTARTING status
        await fetchContainers(false);
        console.log('Containers updated');
        
        // Poll for final status after agent processes
        setTimeout(async () => {
          console.log('Checking final restart status...');
          await fetchContainers(false);
          setSuccess('Container is now running');
        }, 10000);
      } else {
        setError(response.message || 'Failed to restart container');
      }
    } catch (err) {
      console.error('Restart error:', err);
      setError(err.response?.data?.message || err.message || 'Failed to restart container');
    } finally {
      setActionLoading(null);
    }
  };

  const handleDeleteContainer = async (id) => {
    console.log('Delete clicked for container ID:', id);
    if (window.confirm('Are you sure you want to delete this container?')) {
      console.log('Delete confirmed, sending request...');
      setError('');
      setSuccess('');
      setActionLoading(id);
      try {
        const response = await containerService.deleteContainer(id);
        console.log('Delete response:', response);
        if (response.success) {
          setSuccess('Container deleted successfully');
        }
        fetchContainers(false);
      } catch (err) {
        console.error('Delete error:', err);
        setError(err.response?.data?.message || 'Failed to delete container');
      } finally {
        setActionLoading(null);
      }
    } else {
      console.log('Delete cancelled by user');
    }
  };

  const getStatusColor = (status) => {
    const colors = {
      RUNNING: 'success',
      STOPPED: 'default',
      STOPPING: 'warning',
      RESTARTING: 'info',
      PENDING: 'warning',
      CREATING: 'info',
      FAILED: 'error',
    };
    return colors[status] || 'default';
  };

  const getStatusIcon = (status) => {
    if (status === 'STOPPING' || status === 'RESTARTING' || status === 'CREATING') {
      return <CircularProgress size={16} sx={{ ml: 1 }} />;
    }
    return null;
  };

  if (loading) {
    return (
      <StudentLayout>
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
          <CircularProgress />
        </Box>
      </StudentLayout>
    );
  }

  return (
    <StudentLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3 }}>
        <Box>
          <Typography variant="h4" gutterBottom fontWeight="bold">
            My Containers
          </Typography>
          <Typography variant="body1" color="text.secondary">
            Create and manage your containers
          </Typography>
        </Box>
        <Button
          variant="contained"
          startIcon={<Add />}
          onClick={() => {
            setCreateError('');
            setCreateDialog(true);
          }}
        >
          Create Container
        </Button>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }}>{success}</Alert>}

      <TableContainer component={Paper}>
        <Table>
          <TableHead>
            <TableRow>
              <TableCell><strong>Image</strong></TableCell>
              <TableCell><strong>Status</strong></TableCell>
              <TableCell><strong>CPU</strong></TableCell>
              <TableCell><strong>RAM</strong></TableCell>
              <TableCell><strong>Device</strong></TableCell>
              <TableCell><strong>Expires</strong></TableCell>
              <TableCell><strong>Actions</strong></TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {containers.length === 0 ? (
              <TableRow>
                <TableCell colSpan={7} align="center">
                  <Typography variant="body2" color="text.secondary">
                    No containers found. Click "Create Container" to get started.
                  </Typography>
                </TableCell>
              </TableRow>
            ) : (
              containers.map((container) => (
                <TableRow key={container.id}>
                  <TableCell>{container.image}</TableCell>
                  <TableCell>
                    <Chip
                      label={container.status}
                      color={getStatusColor(container.status)}
                      size="small"
                      icon={getStatusIcon(container.status)}
                    />
                  </TableCell>
                  <TableCell>{container.allocatedCpuCores} cores</TableCell>
                  <TableCell>{(container.allocatedRamBytes / (1024 * 1024 * 1024)).toFixed(1)} GB</TableCell>
                  <TableCell>{container.device?.hostname || 'N/A'}</TableCell>
                  <TableCell>
                    {container.expiresAt
                      ? new Date(container.expiresAt).toLocaleString([], {
                          month: 'short',
                          day: 'numeric',
                          hour: '2-digit',
                          minute: '2-digit',
                        })
                      : '—'}
                  </TableCell>
                  <TableCell>
                    {container.status === 'RUNNING' && (
                      <>
                        <IconButton
                          size="small"
                          color="primary"
                          onClick={() => navigate(`/student/terminal/${container.id}`)}
                          title="Open Terminal"
                          disabled={actionLoading !== null}
                        >
                          <Terminal />
                        </IconButton>
                        <IconButton
                          size="small"
                          color="secondary"
                          onClick={() => handleOpenAccessDialog(container)}
                          title="Ports & Public Access"
                          disabled={actionLoading !== null}
                        >
                          <Public />
                        </IconButton>
                        <IconButton
                          size="small"
                          color="warning"
                          onClick={() => handleStopContainer(container.id)}
                          title="Stop"
                          disabled={actionLoading !== null}
                        >
                          {actionLoading === container.id ? (
                            <CircularProgress size={20} />
                          ) : (
                            <Stop />
                          )}
                        </IconButton>
                      </>
                    )}
                    {(container.status === 'STOPPING' || container.status === 'RESTARTING') && (
                      <IconButton
                        size="small"
                        disabled
                        title={container.status === 'STOPPING' ? 'Stopping...' : 'Restarting...'}
                      >
                        <CircularProgress size={20} />
                      </IconButton>
                    )}
                    {container.status === 'STOPPED' && (
                      <IconButton
                        size="small"
                        color="success"
                        onClick={() => handleRestartContainer(container.id)}
                        title="Restart"
                        disabled={actionLoading !== null}
                      >
                        {actionLoading === container.id ? (
                          <CircularProgress size={20} />
                        ) : (
                          <PlayArrow />
                        )}
                      </IconButton>
                    )}
                    <IconButton
                      size="small"
                      color="error"
                      onClick={() => handleDeleteContainer(container.id)}
                      title="Delete"
                      disabled={actionLoading !== null || container.status === 'STOPPING' || container.status === 'RESTARTING'}
                    >
                      <Delete />
                    </IconButton>
                  </TableCell>
                </TableRow>
              ))
            )}
          </TableBody>
        </Table>
      </TableContainer>

      {/* Create Container Dialog */}
      <Dialog open={createDialog} onClose={() => !creating && setCreateDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Create New Container</DialogTitle>
        <DialogContent>
          {createError && (
            <Alert severity="error" sx={{ mt: 1, mb: 2 }} onClose={() => setCreateError('')}>
              {createError}
            </Alert>
          )}
          <Box sx={{ mt: 1, mb: 2 }}>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 1 }}>
              Quick Workload Presets (click to populate):
            </Typography>
            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1 }}>
              {CONTAINER_PRESETS.map((preset) => (
                <Chip
                  key={preset.label}
                  label={preset.label}
                  clickable
                  size="small"
                  color={newContainer.image === preset.image ? 'primary' : 'default'}
                  variant={newContainer.image === preset.image ? 'filled' : 'outlined'}
                  onClick={() =>
                    setNewContainer((prev) => ({
                      ...prev,
                      image: preset.image,
                      cpuCores: preset.cpuCores,
                      ramBytes: preset.ramGb * GB_BYTES,
                      diskBytes: preset.diskGb * GB_BYTES,
                      portsText: preset.portsText,
                      command: preset.command,
                      envText: preset.envText,
                    }))
                  }
                />
              ))}
            </Box>
          </Box>
          <Grid container spacing={2}>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label="Image Name"
                value={newContainer.image}
                onChange={(e) => setNewContainer({ ...newContainer, image: e.target.value })}
                helperText="e.g., ubuntu:latest, python:3.11-slim, nginx:alpine"
              />
            </Grid>
            <Grid item xs={12} sm={4}>
              <TextField
                fullWidth
                type="number"
                label="CPU Cores"
                value={newContainer.cpuCores}
                onChange={(e) => {
                  const cores = Math.max(1, Math.min(8, parseInt(e.target.value, 10) || 1));
                  setNewContainer({ ...newContainer, cpuCores: cores });
                }}
                inputProps={{ min: 1, max: 8 }}
              />
            </Grid>
            <Grid item xs={12} sm={4}>
              <TextField
                fullWidth
                type="number"
                label="RAM (GB)"
                value={Math.round(newContainer.ramBytes / GB_BYTES)}
                onChange={(e) => {
                  const gb = Math.max(1, Math.min(16, parseInt(e.target.value, 10) || 1));
                  setNewContainer({ ...newContainer, ramBytes: gb * GB_BYTES });
                }}
                inputProps={{ min: 1, max: 16 }}
              />
            </Grid>
            <Grid item xs={12} sm={4}>
              <TextField
                fullWidth
                type="number"
                label="Disk Size (GB)"
                value={Math.round((newContainer.diskBytes || 10 * GB_BYTES) / GB_BYTES)}
                onChange={(e) => {
                  const gb = Math.max(10, Math.min(100, parseInt(e.target.value, 10) || 10));
                  setNewContainer({ ...newContainer, diskBytes: gb * GB_BYTES });
                }}
                inputProps={{ min: 10, max: 100 }}
              />
            </Grid>
            <Grid item xs={12} sm={customMinutesMode ? 6 : 12}>
              <TextField
                select
                fullWidth
                label="Required Duration"
                value={customMinutesMode ? 'custom' : newContainer.lifetimeMs}
                onChange={(e) => {
                  const val = e.target.value;
                  if (val === 'custom') {
                    setCustomMinutesMode(true);
                  } else {
                    setCustomMinutesMode(false);
                    setNewContainer({ ...newContainer, lifetimeMs: Number(val) });
                  }
                }}
                helperText="Scheduler verifies a device is free of lab classes for your entire requested duration"
              >
                {DURATION_OPTIONS.map((opt) => (
                  <MenuItem key={opt.ms} value={opt.ms}>
                    {opt.label}
                  </MenuItem>
                ))}
                <MenuItem value="custom">Custom (minutes)...</MenuItem>
              </TextField>
            </Grid>
            {customMinutesMode && (
              <Grid item xs={12} sm={6}>
                <TextField
                  fullWidth
                  type="number"
                  label="Custom Duration (Minutes)"
                  value={Math.round((newContainer.lifetimeMs || 3600000) / 60000)}
                  onChange={(e) => {
                    const mins = Math.max(5, Math.min(10080, parseInt(e.target.value, 10) || 30));
                    setNewContainer({ ...newContainer, lifetimeMs: mins * 60 * 1000 });
                  }}
                  inputProps={{ min: 5, max: 10080 }}
                  helperText="Min 5 minutes, max 7 days (10080 min)"
                />
              </Grid>
            )}
            <Grid item xs={12}>
              <TextField
                fullWidth
                label="Exposed Ports (optional)"
                placeholder="e.g., 80, 3000, 8000, 5432"
                value={newContainer.portsText}
                onChange={(e) => setNewContainer({ ...newContainer, portsText: e.target.value })}
                helperText="Dockerfile EXPOSE ports are published automatically; list extra ports here if needed."
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label="Startup Command (optional)"
                placeholder="Leave blank to run the Docker image's default service"
                value={newContainer.command}
                onChange={(e) => setNewContainer({ ...newContainer, command: e.target.value })}
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                multiline
                minRows={2}
                label="Environment Variables (optional)"
                placeholder={"POSTGRES_PASSWORD=mysecret\nNODE_ENV=production"}
                value={newContainer.envText}
                onChange={(e) => setNewContainer({ ...newContainer, envText: e.target.value })}
                helperText="One KEY=VALUE per line"
              />
            </Grid>
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setCreateDialog(false)}>Cancel</Button>
          <Button
            onClick={handleCreateContainer}
            variant="contained"
            disabled={creating}
          >
            {creating ? <CircularProgress size={24} /> : 'Create'}
          </Button>
        </DialogActions>
      </Dialog>

      {/* Ports & Anywhere Access Dialog */}
      {(() => {
        const activeContainer = containers.find((c) => c.id === accessContainerId);
        const portMappings = parseJsonMap(activeContainer?.portMappingsJson);
        const serviceUrls = parseJsonMap(activeContainer?.serviceUrlsJson);
        const lanIp = activeContainer?.device?.ipAddress;

        return (
          <Dialog
            open={Boolean(activeContainer)}
            onClose={() => !exposing && setAccessContainerId(null)}
            maxWidth="sm"
            fullWidth
          >
            <DialogTitle sx={{ fontWeight: 'bold' }}>
              Ports & Remote Access — {activeContainer?.image}
            </DialogTitle>
            <DialogContent>
              {accessError && <Alert severity="error" sx={{ mb: 2 }}>{accessError}</Alert>}

              <Typography variant="subtitle2" fontWeight="bold" gutterBottom>
                Published Container Ports
              </Typography>
              {Object.keys(portMappings).length === 0 ? (
                <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                  No published ports recorded yet. Include ports in <strong>Exposed Ports</strong> when creating a container (or use an image with <code>EXPOSE</code>).
                </Typography>
              ) : (
                <Box sx={{ display: 'flex', flexDirection: 'column', gap: 1, mb: 2 }}>
                  {Object.entries(portMappings).map(([cPort, hPort]) => (
                    <Box
                      key={cPort}
                      sx={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', p: 1, bgcolor: 'grey.50', borderRadius: 1 }}
                    >
                      <Typography variant="body2" sx={{ fontFamily: 'monospace' }}>
                        Container <strong>:{cPort}</strong> → {lanIp ? `${lanIp}:${hPort}` : `Host :${hPort}`} (Campus LAN)
                      </Typography>
                      <Box>
                        <Button size="small" onClick={() => setTargetPort(cPort)}>Select</Button>
                        {lanIp && (
                          <IconButton
                            size="small"
                            title="Copy LAN address"
                            onClick={() => navigator.clipboard.writeText(`${lanIp}:${hPort}`)}
                          >
                            <ContentCopy fontSize="small" />
                          </IconButton>
                        )}
                      </Box>
                    </Box>
                  ))}
                </Box>
              )}

              <Divider sx={{ my: 2 }} />

              <Typography variant="subtitle2" fontWeight="bold" gutterBottom>
                1. Web / HTTP URL (Works From Anywhere via HTTPS)
              </Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                Creates a dedicated Cloudflare Quick Tunnel URL for web apps, APIs, Jupyter, or dashboards.
              </Typography>
              <Box sx={{ display: 'flex', gap: 1, alignItems: 'center', mb: 2 }}>
                <TextField
                  size="small"
                  label="Container Port"
                  value={targetPort}
                  onChange={(e) => setTargetPort(e.target.value)}
                  sx={{ width: 140 }}
                />
                <Button
                  variant="contained"
                  onClick={handleExposeWebPort}
                  disabled={exposing}
                  startIcon={exposing ? <CircularProgress size={16} color="inherit" /> : <Public />}
                >
                  {exposing ? 'Starting Tunnel...' : 'Open Web URL'}
                </Button>
              </Box>

              {Object.entries(serviceUrls).map(([cPort, url]) => (
                <Alert
                  key={cPort}
                  severity="success"
                  sx={{ mb: 1 }}
                  action={
                    <IconButton size="small" color="inherit" title="Close Tunnel" onClick={() => handleCloseWebTunnel(cPort)}>
                      <Close fontSize="small" />
                    </IconButton>
                  }
                >
                  Port <strong>{cPort}</strong>:{' '}
                  <MuiLink href={url} target="_blank" rel="noopener noreferrer" sx={{ fontWeight: 'bold' }}>
                    {url} <OpenInNew sx={{ fontSize: 14, verticalAlign: 'middle' }} />
                  </MuiLink>
                </Alert>
              ))}

              <Divider sx={{ my: 2 }} />

              <Typography variant="subtitle2" fontWeight="bold" gutterBottom>
                2. Raw TCP Bridge (Postgres, MySQL, Redis, SSH — Anywhere)
              </Typography>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                Download a tiny zero-dependency Python 3 bridge and run it on your laptop to connect any TCP tool directly to <code>127.0.0.1:{targetPort || 'PORT'}</code>:
              </Typography>
              <Button
                variant="outlined"
                startIcon={<Download />}
                onClick={() => handleDownloadTcpBridge(activeContainer, targetPort)}
              >
                Download Bridge (cc_tunnel_{targetPort || 'port'}.py)
              </Button>
            </DialogContent>
            <DialogActions>
              <Button onClick={() => setAccessContainerId(null)} disabled={exposing}>
                Close
              </Button>
            </DialogActions>
          </Dialog>
        );
      })()}
    </StudentLayout>
  );
}

export default Containers;
