import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Box,
  Grid,
  Paper,
  Typography,
  Card,
  CardContent,
  CircularProgress,
  Alert,
  Button,
  LinearProgress,
  Chip,
  Divider,
} from '@mui/material';
import {
  Computer,
  People,
  CloudQueue,
  Memory,
  Download,
} from '@mui/icons-material';
import AdminLayout from '../../components/AdminLayout';
import { organizationService } from '../../services/organization';

const GB = 1024 * 1024 * 1024;

function formatGb(bytes) {
  if (!bytes) return '0.0';
  return (bytes / GB).toFixed(1);
}

function escapeCsv(value) {
  if (value === null || value === undefined) return '""';
  const str = String(value).replace(/"/g, '""');
  return `"${str}"`;
}

function Dashboard() {
  const navigate = useNavigate();
  const [stats, setStats] = useState(null);
  const [devices, setDevices] = useState([]);
  const [containers, setContainers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');

  useEffect(() => {
    fetchStats();
  }, []);

  const fetchStats = async () => {
    try {
      const [statsRes, devicesRes, containersRes] = await Promise.allSettled([
        organizationService.getStats(),
        organizationService.getDevices(),
        organizationService.getContainers(),
      ]);

      if (statsRes.status === 'fulfilled' && statsRes.value.success) {
        setStats(statsRes.value.data);
      } else {
        setError('Failed to load statistics');
      }

      if (devicesRes.status === 'fulfilled' && devicesRes.value.success) {
        setDevices(devicesRes.value.data || []);
      }

      if (containersRes.status === 'fulfilled' && containersRes.value.success) {
        setContainers(containersRes.value.data || []);
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load statistics');
    } finally {
      setLoading(false);
    }
  };

  const handleExportCsv = () => {
    const rows = [
      ['CampusCompute Organization Report', stats?.organizationName || 'Organization', new Date().toISOString()],
      [],
      ['SUMMARY METRICS'],
      ['Metric', 'Value'],
      ['Total Devices', stats?.devices?.total ?? 0],
      ['Online Devices', stats?.devices?.online ?? 0],
      ['Offline Devices', stats?.devices?.offline ?? 0],
      ['Total Students', stats?.students?.total ?? 0],
      ['Approved Students', stats?.students?.approved ?? 0],
      ['Total Containers', stats?.containers?.total ?? 0],
      ['Running Containers', stats?.containers?.running ?? 0],
      ['Total CPU Cores', stats?.resources?.totalCpuCores ?? 0],
      ['Used CPU Cores', stats?.resources?.usedCpuCores ?? 0],
      ['Total RAM (GB)', formatGb(stats?.resources?.totalRamBytes)],
      ['Used RAM (GB)', formatGb(stats?.resources?.usedRamBytes)],
      [],
      ['COMPUTE NODES'],
      ['Hostname', 'Lab', 'Status', 'CPU Used', 'CPU Total', 'RAM Used (GB)', 'RAM Total (GB)', 'CPU Load %', 'RAM Load %', 'Active Containers', 'Last Heartbeat'],
      ...devices.map((d) => [
        d.hostname,
        d.labName || 'Unassigned',
        d.status,
        d.usedCpuCores ?? 0,
        d.totalCpuCores ?? 0,
        formatGb(d.usedRamBytes),
        formatGb(d.totalRamBytes),
        (d.cpuLoadPercent ?? 0).toFixed(1),
        (d.ramLoadPercent ?? 0).toFixed(1),
        d.activeContainers ?? 0,
        d.lastHeartbeat || '',
      ]),
      [],
      ['CONTAINERS'],
      ['ID', 'Name', 'Image', 'Status', 'CPU Cores', 'RAM (GB)', 'Device', 'Owner Email', 'Created At'],
      ...containers.map((c) => [
        c.id,
        c.containerName,
        c.image,
        c.status,
        c.cpuCores ?? 0,
        formatGb(c.ramBytes),
        c.device?.hostname || 'Unassigned',
        c.user?.email || '',
        c.createdAt || '',
      ]),
    ];

    const csv = rows.map((row) => row.map(escapeCsv).join(',')).join('\n');
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    const code = (stats?.organizationCode || 'campuscompute').toLowerCase();
    link.download = `${code}_analytics_${new Date().toISOString().slice(0, 10)}.csv`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  };

  const StatCard = ({ title, value, subtitle, icon, color, onClick }) => (
    <Card 
      elevation={2}
      onClick={onClick}
      sx={onClick ? { cursor: 'pointer', transition: 'all 0.2s', '&:hover': { transform: 'translateY(-3px)', boxShadow: 4 } } : {}}
    >
      <CardContent>
        <Box sx={{ display: 'flex', alignItems: 'center', mb: 2 }}>
          <Box
            sx={{
              bgcolor: `${color}.light`,
              p: 1,
              borderRadius: 2,
              mr: 2,
              display: 'flex',
            }}
          >
            {icon}
          </Box>
          <Typography variant="h6" color="text.secondary">
            {title}
          </Typography>
        </Box>
        <Typography variant="h3" fontWeight="bold">
          {value}
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          {subtitle}
        </Typography>
      </CardContent>
    </Card>
  );

  if (loading) {
    return (
      <AdminLayout>
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
          <CircularProgress />
        </Box>
      </AdminLayout>
    );
  }

  if (error) {
    return (
      <AdminLayout>
        <Alert severity="error">{error}</Alert>
      </AdminLayout>
    );
  }

  const cpuPct = Math.min(100, Math.max(0, stats?.resources?.cpuUtilizationPercent || 0));
  const ramPct = Math.min(100, Math.max(0, stats?.resources?.ramUtilizationPercent || 0));

  return (
    <AdminLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" gutterBottom fontWeight="bold">
            Dashboard
          </Typography>
          <Typography variant="body1" color="text.secondary">
            {stats?.organizationName || 'Organization'} - Overview & Cluster Analytics
          </Typography>
        </Box>
        <Button
          variant="outlined"
          startIcon={<Download />}
          onClick={handleExportCsv}
        >
          Export CSV Report
        </Button>
      </Box>

      <Grid container spacing={3}>
        {/* Device Stats */}
        <Grid item xs={12} sm={6} md={3}>
          <StatCard
            title="Devices Online"
            value={`${stats?.devices?.online || 0}/${stats?.devices?.total || 0}`}
            subtitle={`${stats?.devices?.offline || 0} offline, ${stats?.devices?.busy || 0} busy`}
            icon={<Computer color="primary" />}
            color="primary"
            onClick={() => navigate('/admin/devices')}
          />
        </Grid>

        {/* Student Stats */}
        <Grid item xs={12} sm={6} md={3}>
          <StatCard
            title="Active Students"
            value={stats?.students?.approved || 0}
            subtitle={`${stats?.students?.pending || 0} pending approval`}
            icon={<People color="success" />}
            color="success"
            onClick={() => navigate('/admin/students')}
          />
        </Grid>

        {/* Container Stats */}
        <Grid item xs={12} sm={6} md={3}>
          <StatCard
            title="Containers Running"
            value={stats?.containers?.running || 0}
            subtitle={`${stats?.containers?.total || 0} total containers`}
            icon={<CloudQueue color="info" />}
            color="info"
            onClick={() => navigate('/admin/containers')}
          />
        </Grid>

        {/* CPU Usage */}
        <Grid item xs={12} sm={6} md={3}>
          <StatCard
            title="CPU Utilization"
            value={`${cpuPct.toFixed(1)}%`}
            subtitle={`${stats?.resources?.availableCpuCores || 0} cores available`}
            icon={<Memory color="warning" />}
            color="warning"
          />
        </Grid>
      </Grid>

      {/* Resource Details & Utilization Bars */}
      <Grid container spacing={3} sx={{ mt: 2 }}>
        <Grid item xs={12} md={6}>
          <Paper elevation={2} sx={{ p: 3, height: '100%' }}>
            <Typography variant="h6" gutterBottom>
              Cluster Resource Utilization
            </Typography>
            <Box sx={{ mt: 2 }}>
              <Box sx={{ mb: 3 }}>
                <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.75 }}>
                  <Typography variant="body2" fontWeight="medium">CPU Allocation</Typography>
                  <Typography variant="body2" fontWeight="bold">
                    {stats?.resources?.usedCpuCores || 0} / {stats?.resources?.totalCpuCores || 0} cores ({cpuPct.toFixed(1)}%)
                  </Typography>
                </Box>
                <LinearProgress
                  variant="determinate"
                  value={cpuPct}
                  color={cpuPct > 85 ? 'error' : cpuPct > 65 ? 'warning' : 'primary'}
                  sx={{ height: 10, borderRadius: 5 }}
                />
                <Typography variant="caption" color="text.secondary">
                  {stats?.resources?.availableCpuCores || 0} cores available for scheduling
                </Typography>
              </Box>

              <Box sx={{ mb: 2 }}>
                <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.75 }}>
                  <Typography variant="body2" fontWeight="medium">RAM Allocation</Typography>
                  <Typography variant="body2" fontWeight="bold">
                    {formatGb(stats?.resources?.usedRamBytes)} / {formatGb(stats?.resources?.totalRamBytes)} GB ({ramPct.toFixed(1)}%)
                  </Typography>
                </Box>
                <LinearProgress
                  variant="determinate"
                  value={ramPct}
                  color={ramPct > 85 ? 'error' : ramPct > 65 ? 'warning' : 'success'}
                  sx={{ height: 10, borderRadius: 5 }}
                />
                <Typography variant="caption" color="text.secondary">
                  {formatGb(stats?.resources?.availableRamBytes)} GB RAM available across cluster
                </Typography>
              </Box>
            </Box>
          </Paper>
        </Grid>

        <Grid item xs={12} md={6}>
          <Paper elevation={2} sx={{ p: 3, height: '100%' }}>
            <Typography variant="h6" gutterBottom>
              Container & Fleet Breakdown
            </Typography>
            <Box sx={{ mt: 2 }}>
              <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 1 }}>
                <Typography variant="body2">Total / Online Devices</Typography>
                <Typography variant="body2" fontWeight="bold">
                  {stats?.devices?.total || 0} total / {stats?.devices?.online || 0} online
                </Typography>
              </Box>
              <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 1 }}>
                <Typography variant="body2">Devices in Maintenance</Typography>
                <Typography variant="body2" fontWeight="bold">
                  {stats?.devices?.maintenance || 0}
                </Typography>
              </Box>
              <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 1, mt: 2 }}>
                <Typography variant="body2">Total Students (Approved)</Typography>
                <Typography variant="body2" fontWeight="bold" color="success.main">
                  {stats?.students?.total || 0} ({stats?.students?.approved || 0} approved)
                </Typography>
              </Box>
              <Divider sx={{ my: 1.5 }} />
              <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap', mt: 1 }}>
                <Chip size="small" color="success" label={`Running: ${stats?.containers?.running || 0}`} />
                <Chip size="small" color="default" label={`Stopped: ${stats?.containers?.stopped || 0}`} />
                <Chip size="small" color="warning" label={`Pending: ${stats?.containers?.pending || 0}`} />
                <Chip size="small" color="error" label={`Failed: ${stats?.containers?.failed || 0}`} />
              </Box>
            </Box>
          </Paper>
        </Grid>

        {/* Per-Node Utilization Chart */}
        <Grid item xs={12}>
          <Paper elevation={2} sx={{ p: 3 }}>
            <Typography variant="h6" gutterBottom>
              Per-Node Resource Utilization ({devices.length} Nodes)
            </Typography>
            {devices.length === 0 ? (
              <Typography variant="body2" color="text.secondary">
                No compute devices registered yet.
              </Typography>
            ) : (
              <Grid container spacing={2} sx={{ mt: 0.5 }}>
                {devices.map((device) => {
                  const devCpuPct = device.totalCpuCores
                    ? Math.min(100, ((device.usedCpuCores || 0) * 100) / device.totalCpuCores)
                    : 0;
                  const devRamPct = device.totalRamBytes
                    ? Math.min(100, ((device.usedRamBytes || 0) * 100) / device.totalRamBytes)
                    : 0;
                  return (
                    <Grid item xs={12} md={6} key={device.id}>
                      <Box sx={{ p: 2, border: '1px solid', borderColor: 'divider', borderRadius: 2 }}>
                        <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
                          <Box>
                            <Typography variant="subtitle2" fontWeight="bold">{device.hostname}</Typography>
                            <Typography variant="caption" color="text.secondary">
                              Lab: {device.labName || 'Unassigned'} • Containers: {device.activeContainers || 0}
                            </Typography>
                          </Box>
                          <Chip
                            size="small"
                            label={device.status}
                            color={device.status === 'ONLINE' ? 'success' : 'error'}
                          />
                        </Box>

                        <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                          <Typography variant="caption">
                            CPU: {device.usedCpuCores || 0}/{device.totalCpuCores || 0} cores (Host load: {(device.cpuLoadPercent || 0).toFixed(0)}%)
                          </Typography>
                          <Typography variant="caption" fontWeight="bold">{devCpuPct.toFixed(0)}%</Typography>
                        </Box>
                        <LinearProgress variant="determinate" value={devCpuPct} sx={{ height: 6, borderRadius: 3, mb: 1 }} />

                        <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                          <Typography variant="caption">
                            RAM: {formatGb(device.usedRamBytes)}/{formatGb(device.totalRamBytes)} GB
                          </Typography>
                          <Typography variant="caption" fontWeight="bold">{devRamPct.toFixed(0)}%</Typography>
                        </Box>
                        <LinearProgress variant="determinate" value={devRamPct} color="secondary" sx={{ height: 6, borderRadius: 3 }} />
                      </Box>
                    </Grid>
                  );
                })}
              </Grid>
            )}
          </Paper>
        </Grid>
      </Grid>
    </AdminLayout>
  );
}

export default Dashboard;
