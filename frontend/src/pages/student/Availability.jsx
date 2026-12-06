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
  TextField,
  MenuItem,
  Tooltip,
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
  Search,
  Schedule,
} from '@mui/icons-material';
import StudentLayout from '../../components/StudentLayout';
import { containerService } from '../../services/container';

const DURATION_CHOICES = [
  { label: '30 minutes', ms: 30 * 60 * 1000 },
  { label: '1 hour', ms: 60 * 60 * 1000 },
  { label: '2 hours', ms: 2 * 60 * 60 * 1000 },
  { label: '4 hours', ms: 4 * 60 * 60 * 1000 },
  { label: '6 hours', ms: 6 * 60 * 60 * 1000 },
  { label: '8 hours', ms: 8 * 60 * 60 * 1000 },
  { label: '12 hours', ms: 12 * 60 * 60 * 1000 },
  { label: '24 hours', ms: 24 * 60 * 60 * 1000 },
];

const SEGMENT_COLORS = {
  FREE: '#2e7d32',
  BOOKED: '#ed6c02',
  CLOSED: '#d32f2f',
  OFFLINE: '#9e9e9e',
};

function formatDateTimeRange(startIso, endIso) {
  if (!startIso || !endIso) return '—';
  const s = new Date(startIso);
  const e = new Date(endIso);
  const sameDay = s.toDateString() === e.toDateString();
  const sStr = s.toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
  const eStr = sameDay
    ? e.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
    : e.toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
  return `${sStr} → ${eStr}`;
}

function formatDurationMinutes(mins) {
  if (mins === null || mins === undefined) return 'Unlimited';
  if (mins <= 0) return '0m';
  const d = Math.floor(mins / (60 * 24));
  const h = Math.floor((mins % (60 * 24)) / 60);
  const m = mins % 60;
  if (d > 0) return `${d}d ${h}h`;
  if (h > 0 && m > 0) return `${h}h ${m}m`;
  if (h > 0) return `${h}h`;
  return `${m}m`;
}

function Availability() {
  const navigate = useNavigate();
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState('');

  // Requirement / Feasibility Finder state
  const [reqQuery, setReqQuery] = useState({
    cpuCores: 1,
    ramGb: 1,
    diskGb: 10,
    durationMs: 4 * 60 * 60 * 1000,
  });
  const [checking, setChecking] = useState(false);
  const [checkResult, setCheckResult] = useState(null);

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

  const handleCheckRequirement = async () => {
    setChecking(true);
    try {
      const res = await containerService.checkAvailability(reqQuery);
      if (res.success) {
        setCheckResult(res.data);
      } else {
        setCheckResult({ status: 'ERROR', headline: res.message || 'Check failed', matchingSlots: [] });
      }
    } catch (err) {
      setCheckResult({
        status: 'ERROR',
        headline: err.response?.data?.message || 'Failed to check requirement feasibility',
        matchingSlots: [],
      });
    } finally {
      setChecking(false);
    }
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
            label={`FREE FOR ${formatDurationMinutes(node.freeMinutes)}`}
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

  const launchWithParams = (params) => {
    const qs = new URLSearchParams(params).toString();
    navigate(`/student/containers?${qs}`);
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
  const earliestFuture = summary?.earliestFutureAvailable;
  const horizonHours = summary?.timelineHorizonHours || 48;
  const totalHorizonMins = horizonHours * 60;

  return (
    <StudentLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Resource & Time Availability
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Live {horizonHours}-hour cluster availability forecast across lab schedules and active container expirations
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

      {/* Next Available Callout Banner when 0 nodes are free right now */}
      {summary.freeNowNodes === 0 && earliestFuture && (
        <Alert severity="info" icon={<Schedule />} sx={{ mb: 3 }}>
          <Typography variant="subtitle2" fontWeight="bold">
            No nodes are free right at this moment — next cluster capacity opens in{' '}
            {formatDurationMinutes(earliestFuture.minutesUntilOpen)}:
          </Typography>
          <Typography variant="body2">
            <strong>{earliestFuture.hostname}</strong> ({earliestFuture.labName}) opens{' '}
            <strong>{formatDateTimeRange(earliestFuture.startTime, earliestFuture.endTime)}</strong> (
            {formatDurationMinutes(earliestFuture.durationMinutes)} open window —{' '}
            {earliestFuture.minCpuCores} CPU cores / {earliestFuture.minRamGb} GB RAM free).
          </Typography>
        </Alert>
      )}

      {/* Top Summary Cards */}
      <Grid container spacing={2.5} sx={{ mb: 3 }}>
        <Grid item xs={12} sm={6} md={3}>
          <Card elevation={2}>
            <CardContent>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                <Computer color="success" />
                <Typography variant="subtitle2" color="text.secondary">Available Nodes Right Now</Typography>
              </Box>
              <Typography variant="h3" fontWeight="bold" color={summary.freeNowNodes > 0 ? 'success.main' : 'text.primary'}>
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
                {earliestFuture && summary.freeNowNodes === 0
                  ? `Next: ${earliestFuture.minCpuCores}c / ${earliestFuture.minRamGb}GB at ${new Date(earliestFuture.startTime).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}`
                  : 'Max CPU & RAM requestable on one node'}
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
        {/* Interactive Requirement & Earliest-Slot Finder */}
        <Grid item xs={12}>
          <Paper elevation={2} sx={{ p: 2.5 }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <Search color="primary" />
              <Typography variant="h6">Check When My Request Fits (Earliest Window Finder)</Typography>
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Enter your target CPU, RAM, Disk, and Duration to find exact &ldquo;From → To&rdquo; time windows when those resources are open across the next {horizonHours} hours.
            </Typography>
            <Grid container spacing={2} alignItems="center">
              <Grid item xs={6} sm={2}>
                <TextField
                  fullWidth
                  size="small"
                  type="number"
                  label="CPU Cores"
                  value={reqQuery.cpuCores}
                  onChange={(e) => setReqQuery({ ...reqQuery, cpuCores: Math.max(1, Math.min(8, parseInt(e.target.value, 10) || 1)) })}
                  inputProps={{ min: 1, max: 8 }}
                />
              </Grid>
              <Grid item xs={6} sm={2}>
                <TextField
                  fullWidth
                  size="small"
                  type="number"
                  label="RAM (GB)"
                  value={reqQuery.ramGb}
                  onChange={(e) => setReqQuery({ ...reqQuery, ramGb: Math.max(1, Math.min(16, parseInt(e.target.value, 10) || 1)) })}
                  inputProps={{ min: 1, max: 16 }}
                />
              </Grid>
              <Grid item xs={6} sm={2}>
                <TextField
                  fullWidth
                  size="small"
                  type="number"
                  label="Disk (GB)"
                  value={reqQuery.diskGb}
                  onChange={(e) => setReqQuery({ ...reqQuery, diskGb: Math.max(10, Math.min(100, parseInt(e.target.value, 10) || 10)) })}
                  inputProps={{ min: 10, max: 100 }}
                />
              </Grid>
              <Grid item xs={6} sm={3}>
                <TextField
                  select
                  fullWidth
                  size="small"
                  label="Required Duration"
                  value={reqQuery.durationMs}
                  onChange={(e) => setReqQuery({ ...reqQuery, durationMs: Number(e.target.value) })}
                >
                  {DURATION_CHOICES.map((opt) => (
                    <MenuItem key={opt.ms} value={opt.ms}>{opt.label}</MenuItem>
                  ))}
                </TextField>
              </Grid>
              <Grid item xs={12} sm={3}>
                <Button
                  fullWidth
                  variant="contained"
                  startIcon={checking ? <CircularProgress size={16} color="inherit" /> : <Search />}
                  disabled={checking}
                  onClick={handleCheckRequirement}
                >
                  Find Available Windows
                </Button>
              </Grid>
            </Grid>

            {checkResult && (
              <Box sx={{ mt: 2 }}>
                <Alert
                  severity={
                    checkResult.availableNow
                      ? 'success'
                      : checkResult.status === 'AVAILABLE_LATER'
                      ? 'info'
                      : 'warning'
                  }
                  action={
                    checkResult.availableNow && (
                      <Button
                        color="inherit"
                        size="small"
                        startIcon={<RocketLaunch />}
                        onClick={() =>
                          launchWithParams({
                            cpu: reqQuery.cpuCores,
                            ramGb: reqQuery.ramGb,
                            diskGb: reqQuery.diskGb,
                            durationMs: reqQuery.durationMs,
                          })
                        }
                      >
                        Launch Now
                      </Button>
                    )
                  }
                >
                  <strong>{checkResult.headline}</strong>
                  {checkResult.quotaWarning && (
                    <Typography variant="caption" display="block" sx={{ mt: 0.5 }}>
                      Note: {checkResult.quotaWarning}
                    </Typography>
                  )}
                </Alert>

                {checkResult.matchingSlots && checkResult.matchingSlots.length > 0 && (
                  <TableContainer sx={{ mt: 1.5 }}>
                    <Table size="small">
                      <TableHead>
                        <TableRow>
                          <TableCell><strong>Node</strong></TableCell>
                          <TableCell><strong>Pool / Lab</strong></TableCell>
                          <TableCell><strong>Available From → To</strong></TableCell>
                          <TableCell><strong>Window Length</strong></TableCell>
                          <TableCell><strong>Free Capacity</strong></TableCell>
                          <TableCell align="right"><strong>Status</strong></TableCell>
                        </TableRow>
                      </TableHead>
                      <TableBody>
                        {checkResult.matchingSlots.slice(0, 6).map((slot, idx) => (
                          <TableRow key={idx}>
                            <TableCell><strong>{slot.hostname}</strong></TableCell>
                            <TableCell>{slot.labName}</TableCell>
                            <TableCell>
                              {slot.unlimited
                                ? 'Now → Continuous (No bookings)'
                                : formatDateTimeRange(slot.startTime, slot.endTime)}
                            </TableCell>
                            <TableCell>
                              {slot.unlimited ? 'Unlimited (48h+)' : formatDurationMinutes(slot.windowMinutes)}
                            </TableCell>
                            <TableCell>
                              {slot.availableCpuCores} CPU / {slot.availableRamGb} GB / {slot.availableDiskGb} GB
                            </TableCell>
                            <TableCell align="right">
                              {slot.availableNow ? (
                                <Chip size="small" color="success" label="READY NOW" />
                              ) : (
                                <Chip
                                  size="small"
                                  color="info"
                                  label={`Opens in ${formatDurationMinutes(slot.minutesUntilStart)}`}
                                />
                              )}
                            </TableCell>
                          </TableRow>
                        ))}
                      </TableBody>
                    </Table>
                  </TableContainer>
                )}
              </Box>
            )}
          </Paper>
        </Grid>

        {/* Per-Node 48-Hour Visual Timeline & Free Windows */}
        <Grid item xs={12}>
          <Paper elevation={2} sx={{ p: 2.5 }}>
            <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 1, flexWrap: 'wrap', gap: 1 }}>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1 }}>
                <Computer color="primary" />
                <Typography variant="h6">
                  {horizonHours}-Hour Node Timeline & Open &ldquo;From → To&rdquo; Windows ({nodes.length})
                </Typography>
              </Box>
              <Box sx={{ display: 'flex', gap: 1.5, alignItems: 'center', flexWrap: 'wrap' }}>
                <Chip size="small" sx={{ bgcolor: SEGMENT_COLORS.FREE, color: '#fff' }} label="Free Window" />
                <Chip size="small" sx={{ bgcolor: SEGMENT_COLORS.BOOKED, color: '#fff' }} label="Lab Booked" />
                <Chip size="small" sx={{ bgcolor: SEGMENT_COLORS.CLOSED, color: '#fff' }} label="Closed (No Faculty)" />
                <Chip size="small" sx={{ bgcolor: SEGMENT_COLORS.OFFLINE, color: '#fff' }} label="Offline" />
              </Box>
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
                  const segments = node.timelineSegments || [];
                  const freeWindows = node.freeWindows || [];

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
                        </Typography>

                        {/* 48h Horizontal Timeline Bar */}
                        <Box sx={{ mb: 2 }}>
                          <Box
                            sx={{
                              display: 'flex',
                              width: '100%',
                              height: 22,
                              borderRadius: 1.5,
                              overflow: 'hidden',
                              border: '1px solid',
                              borderColor: 'divider',
                            }}
                          >
                            {segments.map((seg, sIdx) => {
                              const widthPct = Math.max(0.5, (seg.durationMinutes * 100) / totalHorizonMins);
                              return (
                                <Tooltip
                                  key={sIdx}
                                  arrow
                                  title={
                                    <Box sx={{ p: 0.5 }}>
                                      <Typography variant="caption" fontWeight="bold" display="block">
                                        {seg.status}: {formatDateTimeRange(seg.startTime, seg.endTime)} ({formatDurationMinutes(seg.durationMinutes)})
                                      </Typography>
                                      {seg.status === 'FREE' ? (
                                        <Typography variant="caption" display="block">
                                          Available: {seg.availableCpuCores} CPU / {seg.availableRamGb} GB RAM / {seg.availableDiskGb} GB Disk
                                        </Typography>
                                      ) : (
                                        <Typography variant="caption" display="block">{seg.reason}</Typography>
                                      )}
                                    </Box>
                                  }
                                >
                                  <Box
                                    sx={{
                                      width: `${widthPct}%`,
                                      bgcolor: SEGMENT_COLORS[seg.status] || SEGMENT_COLORS.OFFLINE,
                                      opacity: seg.status === 'FREE' && seg.availableCpuCores === 0 ? 0.45 : 0.9,
                                      borderRight: sIdx < segments.length - 1 ? '1px solid rgba(255,255,255,0.4)' : 'none',
                                      cursor: 'pointer',
                                      '&:hover': { opacity: 1 },
                                    }}
                                  />
                                </Tooltip>
                              );
                            })}
                          </Box>
                          <Box sx={{ display: 'flex', justifyContent: 'space-between', mt: 0.5 }}>
                            <Typography variant="caption" color="text.secondary">Now</Typography>
                            <Typography variant="caption" color="text.secondary">+12h</Typography>
                            <Typography variant="caption" color="text.secondary">+24h</Typography>
                            <Typography variant="caption" color="text.secondary">+36h</Typography>
                            <Typography variant="caption" color="text.secondary">+48h</Typography>
                          </Box>
                        </Box>

                        {/* Free From -> To Windows List */}
                        {freeWindows.length > 0 && (
                          <Box sx={{ mb: 1.5 }}>
                            <Typography variant="caption" fontWeight="bold" color="text.secondary" sx={{ display: 'block', mb: 0.5 }}>
                              Open Windows (Next {horizonHours}h):
                            </Typography>
                            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
                              {freeWindows.map((win, wIdx) => (
                                <Chip
                                  key={wIdx}
                                  size="small"
                                  variant={win.availableNow ? 'filled' : 'outlined'}
                                  color="success"
                                  label={
                                    !node.inLab && win.endsAtHorizon
                                      ? `Now → Unlimited (${win.minCpuCores}c / ${win.minRamGb} GB)`
                                      : `${formatDateTimeRange(win.startTime, win.endTime)} (${formatDurationMinutes(win.durationMinutes)} • ${win.minCpuCores}–${win.maxCpuCores}c, ${win.minRamGb}–${win.maxRamGb} GB)`
                                  }
                                />
                              ))}
                            </Box>
                          </Box>
                        )}

                        <Grid container spacing={2}>
                          <Grid item xs={12} sm={6}>
                            <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                              <Typography variant="caption">Current Free CPU: <strong>{node.availableCpuCores}/{node.totalCpuCores} cores</strong></Typography>
                              <Typography variant="caption">{cpuPct.toFixed(0)}% used</Typography>
                            </Box>
                            <LinearProgress variant="determinate" value={cpuPct} sx={{ height: 7, borderRadius: 4 }} />
                          </Grid>
                          <Grid item xs={12} sm={6}>
                            <Box sx={{ display: 'flex', justifyContent: 'space-between', mb: 0.5 }}>
                              <Typography variant="caption">Current Free RAM: <strong>{node.availableRamGb}/{node.totalRamGb} GB</strong></Typography>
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

        {/* Duration Matrix */}
        <Grid item xs={12} lg={7}>
          <Paper elevation={2} sx={{ p: 2.5, height: '100%' }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <AccessTime color="primary" />
              <Typography variant="h6">Maximum Resources Available Starting Now</Typography>
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Max capacity immediately available if you launch a container right now for a given lifetime.
            </Typography>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell><strong>Requested Duration</strong></TableCell>
                    <TableCell><strong>Eligible Nodes</strong></TableCell>
                    <TableCell><strong>Max CPU / RAM</strong></TableCell>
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
                      <TableCell>
                        {row.eligibleNodes > 0 ? `${row.maxCpuCores} cores / ${row.maxRamGb} GB` : '—'}
                      </TableCell>
                      <TableCell align="right">
                        <Button
                          size="small"
                          variant="contained"
                          startIcon={<RocketLaunch />}
                          disabled={row.eligibleNodes === 0}
                          onClick={() => launchWithParams({ durationMs: row.durationMs })}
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
                      <TableCell><strong>From → To</strong></TableCell>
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
                            {formatDateTimeRange(s.startTime, s.endTime)}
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
