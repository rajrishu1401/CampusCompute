import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  Box,
  Typography,
  Paper,
  Grid,
  Card,
  CardContent,
  Chip,
  Button,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  LinearProgress,
  CircularProgress,
  Alert,
  Divider,
} from '@mui/material';
import {
  Refresh,
  CheckCircle,
  AccessTime,
  LockClock,
  Block,
  CloudOff,
  Memory,
  Computer,
  EventBusy,
  RocketLaunch,
} from '@mui/icons-material';
import StudentLayout from '../../components/StudentLayout';
import { containerService } from '../../services/container';

function Availability() {
  const navigate = useNavigate();
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    fetchAvailability(true);
    const interval = setInterval(() => fetchAvailability(false), 20000);
    return () => clearInterval(interval);
  }, []);

  const fetchAvailability = async (initial = false) => {
    if (!initial) setRefreshing(true);
    try {
      const res = await containerService.getAvailability();
      if (res.success) {
        setData(res.data);
        setError('');
      } else {
        setError(res.message || 'Failed to load availability');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load resource availability');
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  };

  const formatMinutes = (mins) => {
    if (mins === null || mins === undefined) return 'Unlimited (7+ days)';
    if (mins <= 0) return '0m';
    const h = Math.floor(mins / 60);
    const m = mins % 60;
    if (h > 0 && m > 0) return `${h}h ${m}m`;
    if (h > 0) return `${h}h`;
    return `${m}m`;
  };

  const renderStatusChip = (node) => {
    switch (node.availabilityStatus) {
      case 'FREE_UNLIMITED':
        return <Chip size="small" color="success" icon={<CheckCircle />} label="FREE (Unlimited)" />;
      case 'FREE_LIMITED':
        return (
          <Chip
            size="small"
            color="info"
            icon={<AccessTime />}
            label={`FREE FOR ${formatMinutes(node.freeMinutes)}`}
          />
        );
      case 'BOOKED_NOW':
        return <Chip size="small" color="warning" icon={<LockClock />} label="BOOKED NOW" />;
      case 'CLOSED':
        return <Chip size="small" color="error" icon={<Block />} label="CLOSED (No Faculty)" />;
      default:
        return <Chip size="small" icon={<CloudOff />} label="OFFLINE" />;
    }
  };

  const handleLaunchWithDuration = (durationMs) => {
    navigate(`/student/containers?durationMs=${durationMs}`);
  };

  if (loading) {
    return (
      <StudentLayout>
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 5 }}>
          <CircularProgress />
        </Box>
      </StudentLayout>
    );
  }

  const summary = data?.summary || {};
  const quota = data?.userQuota || {};
  const durationMatrix = data?.durationMatrix || [];
  const nodes = data?.nodes || [];
  const upcomingSchedules = data?.upcomingSchedules || [];

  return (
    <StudentLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Resource & Time Availability
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Check live CPU, RAM, and lab free-time windows across campus nodes before submitting a container request
          </Typography>
        </Box>
        <Button
          variant="outlined"
          startIcon={refreshing ? <CircularProgress size={16} /> : <Refresh />}
          disabled={refreshing}
          onClick={() => fetchAvailability(false)}
        >
          Refresh Live Status
        </Button>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}

      {/* Top Summary Cards */}
      <Grid container spacing={2.5} sx={{ mb: 3 }}>
        <Grid item xs={12} sm={6} md={3}>
          <Card elevation={2}>
            <CardContent>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                <Computer color="success" />
                <Typography variant="subtitle2" color="text.secondary">Available Nodes Right Now</Typography>
              </Box>
              <Typography variant="h3" fontWeight="bold" color="success.main">
                {summary.freeNowNodes ?? 0}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {summary.freeUnlimitedNodes ?? 0} unlimited • {summary.freeLimitedNodes ?? 0} limited before class
              </Typography>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} sm={6} md={3}>
          <Card elevation={2}>
            <CardContent>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                <Memory color="primary" />
                <Typography variant="subtitle2" color="text.secondary">Best Single Node Free Now</Typography>
              </Box>
              <Typography variant="h4" fontWeight="bold">
                {summary.maxSingleNodeCpuFree ?? 0} cores / {summary.maxSingleNodeRamFreeGb ?? 0} GB
              </Typography>
              <Typography variant="caption" color="text.secondary">
                Max CPU & RAM requestable on one node
              </Typography>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} sm={6} md={3}>
          <Card elevation={2}>
            <CardContent>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                <LockClock color="warning" />
                <Typography variant="subtitle2" color="text.secondary">Paused / Unavailable Nodes</Typography>
              </Box>
              <Typography variant="h3" fontWeight="bold">
                {(summary.bookedNowNodes ?? 0) + (summary.closedLabNodes ?? 0) + (summary.offlineNodes ?? 0)}
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {summary.bookedNowNodes ?? 0} booked • {summary.closedLabNodes ?? 0} closed • {summary.offlineNodes ?? 0} offline
              </Typography>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} sm={6} md={3}>
          <Card elevation={2}>
            <CardContent>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                <CheckCircle color="info" />
                <Typography variant="subtitle2" color="text.secondary">Your Remaining Quota</Typography>
              </Box>
              <Typography variant="h5" fontWeight="bold">
                {quota.remainingContainers ?? 0} containers
              </Typography>
              <Typography variant="caption" color="text.secondary">
                {quota.remainingCpuCores ?? 0} / {quota.maxCpuCores ?? 0} CPU • {quota.remainingRamGb ?? 0} / {quota.maxRamGb ?? 0} GB RAM left
              </Typography>
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      <Grid container spacing={3}>
        {/* Availability by Requested Duration */}
        <Grid item xs={12}>
          <Paper elevation={2} sx={{ p: 2.5 }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <AccessTime color="primary" />
              <Typography variant="h6">Maximum Resources Available by Duration</Typography>
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              See how much CPU, RAM, and Disk you can request right now for a given container lifetime.
            </Typography>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell><strong>Requested Duration</strong></TableCell>
                    <TableCell><strong>Eligible Nodes</strong></TableCell>
                    <TableCell><strong>Max CPU Cores</strong></TableCell>
                    <TableCell><strong>Max RAM</strong></TableCell>
                    <TableCell><strong>Max Disk</strong></TableCell>
                    <TableCell align="right"><strong>Quick Launch</strong></TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {durationMatrix.map((row) => (
                    <TableRow key={row.durationMs} hover>
                      <TableCell><strong>{row.label}</strong></TableCell>
                      <TableCell>
                        <Chip
                          size="small"
                          color={row.eligibleNodes > 0 ? 'success' : 'default'}
                          label={`${row.eligibleNodes} node${row.eligibleNodes === 1 ? '' : 's'}`}
                        />
                      </TableCell>
                      <TableCell>{row.eligibleNodes > 0 ? `${row.maxCpuCores} cores` : '—'}</TableCell>
                      <TableCell>{row.eligibleNodes > 0 ? `${row.maxRamGb} GB` : '—'}</TableCell>
                      <TableCell>{row.eligibleNodes > 0 ? `${row.maxDiskGb} GB` : '—'}</TableCell>
                      <TableCell align="right">
                        <Button
                          size="small"
                          variant="contained"
                          startIcon={<RocketLaunch />}
                          disabled={row.eligibleNodes === 0}
                          onClick={() => handleLaunchWithDuration(row.durationMs)}
                        >
                          Use {row.label}
                        </Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          </Paper>
        </Grid>

        {/* Per-Node Hardware & Time Window Breakdown */}
        <Grid item xs={12} lg={7}>
          <Paper elevation={2} sx={{ p: 2.5, height: '100%' }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <Computer color="primary" />
              <Typography variant="h6">Compute Nodes & Lab Windows ({nodes.length})</Typography>
            </Box>
            <Divider sx={{ mb: 2 }} />
            {nodes.length === 0 ? (
              <Alert severity="info">No compute nodes registered in your organization yet.</Alert>
            ) : (
              <Grid container spacing={2}>
                {nodes.map((node) => {
                  const cpuPct = node.totalCpuCores
                    ? Math.min(100, (node.usedCpuCores * 100) / node.totalCpuCores)
                    : 0;
                  const ramUsedGb = Math.max(0, (node.totalRamGb || 0) - (node.availableRamGb || 0));
                  const ramPct = node.totalRamGb
                    ? Math.min(100, (ramUsedGb * 100) / node.totalRamGb)
                    : 0;
                  return (
                    <Grid item xs={12} key={node.id}>
                      <Box sx={{ p: 2, border: '1px solid', borderColor: 'divider', borderRadius: 2 }}>
                        <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', mb: 1, gap: 1, flexWrap: 'wrap' }}>
                          <Box>
                            <Typography variant="subtitle1" fontWeight="bold">
                              {node.hostname}
                            </Typography>
                            <Typography variant="caption" color="text.secondary">
                              {node.inLab ? `Lab: ${node.labName}` : 'Unassigned Pool'}
                              {node.facultyName ? ` • Faculty: ${node.facultyName}` : ''}
                            </Typography>
                          </Box>
                          {renderStatusChip(node)}
                        </Box>

                        <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
                          {node.statusMessage}
                          {node.nextBookingStart && (
                            <> ({new Date(node.nextBookingStart).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })} – {new Date(node.nextBookingEnd).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })})</>
                          )}
                        </Typography>

                        <Grid container spacing={2}>
                          <Grid item xs={12} sm={6}>
                            <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                              <Typography variant="caption">Free CPU: <strong>{node.availableCpuCores}/{node.totalCpuCores} cores</strong></Typography>
                              <Typography variant="caption">{cpuPct.toFixed(0)}% used</Typography>
                            </Box>
                            <LinearProgress variant="determinate" value={cpuPct} sx={{ height: 7, borderRadius: 4 }} />
                          </Grid>
                          <Grid item xs={12} sm={6}>
                            <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                              <Typography variant="caption">Free RAM: <strong>{node.availableRamGb}/{node.totalRamGb} GB</strong></Typography>
                              <Typography variant="caption">{ramPct.toFixed(0)}% used</Typography>
                            </Box>
                            <LinearProgress variant="determinate" value={ramPct} color="secondary" sx={{ height: 7, borderRadius: 4 }} />
                          </Grid>
                        </Grid>
                      </Box>
                    </Grid>
                  );
                })}
              </Grid>
            )}
          </Paper>
        </Grid>

        {/* Upcoming Lab Schedules (Next 48 Hours) */}
        <Grid item xs={12} lg={5}>
          <Paper elevation={2} sx={{ p: 2.5, height: '100%' }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <EventBusy color="warning" />
              <Typography variant="h6">Upcoming Lab Bookings (48h)</Typography>
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Devices assigned to a lab pause container allocations during these class windows.
            </Typography>
            <Divider sx={{ mb: 2 }} />
            {upcomingSchedules.length === 0 ? (
              <Alert severity="success">
                No scheduled class bookings in the next 48 hours across open faculty-managed labs.
              </Alert>
            ) : (
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell><strong>Lab</strong></TableCell>
                      <TableCell><strong>Window</strong></TableCell>
                      <TableCell><strong>Status</strong></TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {upcomingSchedules.map((s, idx) => (
                      <TableRow key={idx}>
                        <TableCell>
                          <Typography variant="body2" fontWeight="medium">{s.labName}</Typography>
                          <Typography variant="caption" color="text.secondary">{s.description}</Typography>
                        </TableCell>
                        <TableCell>
                          <Typography variant="caption" display="block">
                            {new Date(s.startTime).toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' })}
                          </Typography>
                          <Typography variant="caption" color="text.secondary">
                            to {new Date(s.endTime).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}
                          </Typography>
                        </TableCell>
                        <TableCell>
                          {s.activeNow ? (
                            <Chip size="small" color="warning" label="ACTIVE NOW" />
                          ) : (
                            <Chip size="small" variant="outlined" label={s.recurring ? 'Weekly' : 'Upcoming'} />
                          )}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            )}
          </Paper>
        </Grid>
      </Grid>
    </StudentLayout>
  );
}

export default Availability;
