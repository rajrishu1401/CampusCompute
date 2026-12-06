import { useState, useEffect } from 'react';
import {
  Box,
  Typography,
  Paper,
  Grid,
  Card,
  CardContent,
  Button,
  Chip,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  IconButton,
  CircularProgress,
  Alert,
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  TextField,
  MenuItem,
  FormControlLabel,
  Checkbox,
  Divider,
} from '@mui/material';
import {
  Add,
  Delete,
  EventBusy,
  MeetingRoom,
  Computer,
  LockClock,
  CheckCircle,
} from '@mui/icons-material';
import FacultyLayout from '../../components/FacultyLayout';
import { facultyService } from '../../services/faculty';

const DAYS_OF_WEEK = [
  { value: 0, label: 'Sunday' },
  { value: 1, label: 'Monday' },
  { value: 2, label: 'Tuesday' },
  { value: 3, label: 'Wednesday' },
  { value: 4, label: 'Thursday' },
  { value: 5, label: 'Friday' },
  { value: 6, label: 'Saturday' },
];

function Dashboard() {
  const [labs, setLabs] = useState([]);
  const [reservations, setReservations] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  const [resDialog, setResDialog] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [resForm, setResForm] = useState({
    labId: '',
    startTime: '',
    endTime: '',
    description: '',
    recurring: false,
    dayOfWeek: 1,
  });

  useEffect(() => {
    fetchData();
    const interval = setInterval(fetchData, 20000);
    return () => clearInterval(interval);
  }, []);

  const fetchData = async () => {
    try {
      const [labsRes, resRes] = await Promise.all([
        facultyService.getLabs(),
        facultyService.getReservations(),
      ]);
      if (labsRes.success) setLabs(labsRes.data || []);
      if (resRes.success) setReservations(resRes.data || []);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load faculty lab data');
    } finally {
      setLoading(false);
    }
  };

  const handleOpenBookDialog = (labId = '') => {
    setError('');
    setResForm({
      labId: labId || (labs.length === 1 ? labs[0].id : ''),
      startTime: '',
      endTime: '',
      description: '',
      recurring: false,
      dayOfWeek: new Date().getDay(),
    });
    setResDialog(true);
  };

  const handleCreateReservation = async () => {
    setSubmitting(true);
    setError('');
    setSuccess('');
    try {
      const payload = {
        labId: Number(resForm.labId),
        startTime: resForm.startTime,
        endTime: resForm.endTime,
        description: resForm.description,
        recurring: resForm.recurring,
        dayOfWeek: resForm.recurring ? Number(resForm.dayOfWeek) : null,
        timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Kolkata',
      };
      const res = await facultyService.createReservation(payload);
      if (res.success) {
        setSuccess('Lab timetable booked. Cluster allocations on devices in this lab are blocked during this window.');
        setResDialog(false);
        fetchData();
      } else {
        setError(res.message || 'Failed to book lab timetable');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to book lab timetable');
    } finally {
      setSubmitting(false);
    }
  };

  const handleDeleteReservation = async (id) => {
    if (!window.confirm('Remove this timetable booking? Devices in the lab will return to the compute pool outside other bookings.')) {
      return;
    }
    setError('');
    setSuccess('');
    try {
      const res = await facultyService.deleteReservation(id);
      if (res.success) {
        setSuccess('Reservation removed.');
        fetchData();
      } else {
        setError(res.message || 'Failed to remove reservation');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to remove reservation');
    }
  };

  const totalDevices = labs.reduce((sum, l) => sum + (l.deviceCount || 0), 0);
  const bookedNowCount = labs.filter((l) => l.currentlyBlocked).length;

  return (
    <FacultyLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Faculty Lab Scheduler
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Manage class schedules for your assigned labs. During reserved hours, no containers are scheduled onto devices in that lab.
          </Typography>
        </Box>
        <Button
          variant="contained"
          startIcon={<Add />}
          disabled={labs.length === 0}
          onClick={() => handleOpenBookDialog()}
        >
          Book Lab Time Window
        </Button>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setSuccess('')}>{success}</Alert>}

      {loading ? (
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 5 }}>
          <CircularProgress />
        </Box>
      ) : (
        <>
          {/* Summary Stats */}
          <Grid container spacing={3} sx={{ mb: 3 }}>
            <Grid item xs={12} sm={4}>
              <Card elevation={2}>
                <CardContent>
                  <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                    <MeetingRoom color="primary" />
                    <Typography variant="subtitle1" color="text.secondary">Assigned Labs</Typography>
                  </Box>
                  <Typography variant="h3" fontWeight="bold">{labs.length}</Typography>
                </CardContent>
              </Card>
            </Grid>
            <Grid item xs={12} sm={4}>
              <Card elevation={2}>
                <CardContent>
                  <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                    <Computer color="info" />
                    <Typography variant="subtitle1" color="text.secondary">Managed Lab Devices</Typography>
                  </Box>
                  <Typography variant="h3" fontWeight="bold">{totalDevices}</Typography>
                </CardContent>
              </Card>
            </Grid>
            <Grid item xs={12} sm={4}>
              <Card elevation={2}>
                <CardContent>
                  <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
                    <LockClock color="warning" />
                    <Typography variant="subtitle1" color="text.secondary">Labs Booked Right Now</Typography>
                  </Box>
                  <Typography variant="h3" fontWeight="bold">{bookedNowCount}</Typography>
                </CardContent>
              </Card>
            </Grid>
          </Grid>

          {/* Assigned Labs Cards */}
          <Typography variant="h6" gutterBottom>
            My Assigned Labs
          </Typography>
          {labs.length === 0 ? (
            <Alert severity="info" sx={{ mb: 3 }}>
              No labs are currently assigned to your account. Contact your organization admin to assign a lab.
            </Alert>
          ) : (
            <Grid container spacing={2} sx={{ mb: 4 }}>
              {labs.map((lab) => (
                <Grid item xs={12} md={6} key={lab.id}>
                  <Paper elevation={2} sx={{ p: 2.5, height: '100%' }}>
                    <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', mb: 1.5 }}>
                      <Box>
                        <Typography variant="h6" fontWeight="bold">{lab.name}</Typography>
                        <Typography variant="body2" color="text.secondary">
                          {[lab.building, lab.room, lab.department].filter(Boolean).join(' • ') || 'Campus Lab'}
                        </Typography>
                      </Box>
                      {lab.currentlyBlocked ? (
                        <Chip
                          size="small"
                          color="warning"
                          icon={<LockClock />}
                          label="BOOKED NOW (Pooling Paused)"
                        />
                      ) : (
                        <Chip
                          size="small"
                          color="success"
                          icon={<CheckCircle />}
                          label="OPEN (Pooling Active)"
                        />
                      )}
                    </Box>

                    <Divider sx={{ my: 1.5 }} />

                    <Typography variant="subtitle2" sx={{ mb: 1 }}>
                      Devices in Lab ({lab.deviceCount || 0}):
                    </Typography>
                    <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75, mb: 2 }}>
                      {(!lab.devices || lab.devices.length === 0) ? (
                        <Typography variant="caption" color="text.secondary">
                          No devices assigned to this lab yet.
                        </Typography>
                      ) : (
                        lab.devices.map((d) => (
                          <Chip
                            key={d.id}
                            size="small"
                            variant="outlined"
                            color={d.status === 'ONLINE' ? 'success' : 'default'}
                            label={`${d.hostname} (${d.status})`}
                          />
                        ))
                      )}
                    </Box>

                    <Button
                      size="small"
                      variant="outlined"
                      startIcon={<Add />}
                      onClick={() => handleOpenBookDialog(lab.id)}
                    >
                      Book Time for {lab.name}
                    </Button>
                  </Paper>
                </Grid>
              ))}
            </Grid>
          )}

          {/* Timetable / Reservations Table */}
          <Paper elevation={2} sx={{ p: 2 }}>
            <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
              <EventBusy color="warning" />
              <Typography variant="h6">Lab Timetable Bookings ({reservations.length})</Typography>
            </Box>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
              Any compute node assigned to these labs will strictly reject new container allocations during these windows.
            </Typography>
            <TableContainer>
              <Table size="small">
                <TableHead>
                  <TableRow>
                    <TableCell><strong>Lab</strong></TableCell>
                    <TableCell><strong>Class / Purpose</strong></TableCell>
                    <TableCell><strong>Start Time</strong></TableCell>
                    <TableCell><strong>End Time</strong></TableCell>
                    <TableCell><strong>Type</strong></TableCell>
                    <TableCell align="right"><strong>Actions</strong></TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {reservations.length === 0 ? (
                    <TableRow>
                      <TableCell colSpan={6} align="center">
                        No bookings scheduled for your labs yet.
                      </TableCell>
                    </TableRow>
                  ) : (
                    reservations.map((res) => (
                      <TableRow key={res.id} hover>
                        <TableCell><strong>{res.labName}</strong></TableCell>
                        <TableCell>{res.description || 'Reserved Class Window'}</TableCell>
                        <TableCell>{new Date(res.startTime).toLocaleString()}</TableCell>
                        <TableCell>{new Date(res.endTime).toLocaleString()}</TableCell>
                        <TableCell>
                          {res.recurring ? (
                            <Chip
                              size="small"
                              color="info"
                              label={`Weekly (${DAYS_OF_WEEK.find((d) => d.value === res.dayOfWeek)?.label || 'N/A'})`}
                            />
                          ) : (
                            <Chip size="small" label="One-time" variant="outlined" />
                          )}
                        </TableCell>
                        <TableCell align="right">
                          <IconButton
                            size="small"
                            color="error"
                            title="Remove Time Slot"
                            onClick={() => handleDeleteReservation(res.id)}
                          >
                            <Delete fontSize="small" />
                          </IconButton>
                        </TableCell>
                      </TableRow>
                    ))
                  )}
                </TableBody>
              </Table>
            </TableContainer>
          </Paper>
        </>
      )}

      {/* Book Lab Dialog */}
      <Dialog open={resDialog} onClose={() => !submitting && setResDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Book Lab Timetable Window</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                required
                label="Select Assigned Lab"
                value={resForm.labId}
                onChange={(e) => setResForm({ ...resForm, labId: e.target.value })}
              >
                {labs.map((l) => (
                  <MenuItem key={l.id} value={l.id}>{l.name}</MenuItem>
                ))}
              </TextField>
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                required
                type="datetime-local"
                label="Start Time"
                InputLabelProps={{ shrink: true }}
                value={resForm.startTime}
                onChange={(e) => setResForm({ ...resForm, startTime: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                required
                type="datetime-local"
                label="End Time"
                InputLabelProps={{ shrink: true }}
                value={resForm.endTime}
                onChange={(e) => setResForm({ ...resForm, endTime: e.target.value })}
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                label="Class / Session Title"
                placeholder="e.g., BTech CSE Compiler Design Practical"
                value={resForm.description}
                onChange={(e) => setResForm({ ...resForm, description: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <FormControlLabel
                control={
                  <Checkbox
                    checked={resForm.recurring}
                    onChange={(e) => setResForm({ ...resForm, recurring: e.target.checked })}
                  />
                }
                label="Repeat Weekly"
              />
            </Grid>
            {resForm.recurring && (
              <Grid item xs={12} sm={6}>
                <TextField
                  select
                  fullWidth
                  label="Day of Week"
                  value={resForm.dayOfWeek}
                  onChange={(e) => setResForm({ ...resForm, dayOfWeek: e.target.value })}
                >
                  {DAYS_OF_WEEK.map((d) => (
                    <MenuItem key={d.value} value={d.value}>{d.label}</MenuItem>
                  ))}
                </TextField>
              </Grid>
            )}
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setResDialog(false)} disabled={submitting}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleCreateReservation}
            disabled={submitting || !resForm.labId || !resForm.startTime || !resForm.endTime}
          >
            {submitting ? 'Booking...' : 'Confirm Booking'}
          </Button>
        </DialogActions>
      </Dialog>
    </FacultyLayout>
  );
}

export default Dashboard;
