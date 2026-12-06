import { useState, useEffect } from 'react';
import {
  Box,
  Typography,
  Paper,
  Grid,
  Button,
  TextField,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Chip,
  IconButton,
  CircularProgress,
  Alert,
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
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
  Schedule,
} from '@mui/icons-material';
import AdminLayout from '../../components/AdminLayout';
import { organizationService } from '../../services/organization';

const DAYS_OF_WEEK = [
  { value: 0, label: 'Sunday' },
  { value: 1, label: 'Monday' },
  { value: 2, label: 'Tuesday' },
  { value: 3, label: 'Wednesday' },
  { value: 4, label: 'Thursday' },
  { value: 5, label: 'Friday' },
  { value: 6, label: 'Saturday' },
];

function Labs() {
  const [labs, setLabs] = useState([]);
  const [devices, setDevices] = useState([]);
  const [facultyList, setFacultyList] = useState([]);
  const [reservations, setReservations] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  // Create lab dialog
  const [labDialog, setLabDialog] = useState(false);
  const [labForm, setLabForm] = useState({
    name: '',
    building: '',
    room: '',
    department: '',
    capacity: 30,
    description: '',
  });

  // Assign device dialog
  const [assignDialog, setAssignDialog] = useState(false);
  const [assignForm, setAssignForm] = useState({ labId: '', deviceId: '' });

  // Assign faculty dialog
  const [facultyDialog, setFacultyDialog] = useState(false);
  const [facultyForm, setFacultyForm] = useState({ labId: '', facultyId: '' });

  // Create reservation dialog
  const [resDialog, setResDialog] = useState(false);
  const [resForm, setResForm] = useState({
    labId: '',
    startTime: '',
    endTime: '',
    description: '',
    recurring: false,
    dayOfWeek: 1,
  });

  useEffect(() => {
    fetchAll();
  }, []);

  const fetchAll = async () => {
    setLoading(true);
    setError('');
    try {
      const [labsRes, devicesRes, facRes, resRes] = await Promise.all([
        organizationService.getLabs(),
        organizationService.getDevices(),
        organizationService.getFaculty().catch(() => ({ success: false })),
        organizationService.getReservations(),
      ]);
      if (labsRes.success) setLabs(labsRes.data || []);
      if (devicesRes.success) setDevices(devicesRes.data || []);
      if (facRes?.success) setFacultyList(facRes.data || []);
      if (resRes.success) setReservations(resRes.data || []);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load labs and schedules');
    } finally {
      setLoading(false);
    }
  };

  const handleCreateLab = async () => {
    setError('');
    setSuccess('');
    try {
      const payload = {
        ...labForm,
        capacity: Number(labForm.capacity) || 30,
      };
      const res = await organizationService.createLab(payload);
      if (res.success) {
        setSuccess(`Lab "${payload.name}" created.`);
        setLabDialog(false);
        setLabForm({ name: '', building: '', room: '', department: '', capacity: 30, description: '' });
        fetchAll();
      } else {
        setError(res.message || 'Failed to create lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create lab');
    }
  };

  const handleDeleteLab = async (lab) => {
    if (!window.confirm(`Delete lab "${lab.name}"? Assigned devices will become unassigned.`)) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.deleteLab(lab.id);
      if (res.success) {
        setSuccess(`Lab "${lab.name}" deleted.`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to delete lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete lab');
    }
  };

  const handleAssignDevice = async () => {
    if (!assignForm.labId || !assignForm.deviceId) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.assignDeviceToLab(assignForm.labId, assignForm.deviceId);
      if (res.success) {
        setSuccess('Device assigned to lab successfully.');
        setAssignDialog(false);
        setAssignForm({ labId: '', deviceId: '' });
        fetchAll();
      } else {
        setError(res.message || 'Failed to assign device');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to assign device');
    }
  };

  const handleUnassignDevice = async (device) => {
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.unassignDeviceFromLab(device.id);
      if (res.success) {
        setSuccess(`Removed "${device.hostname}" from lab.`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to remove device from lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to remove device from lab');
    }
  };

  const handleAssignFaculty = async () => {
    if (!facultyForm.labId || !facultyForm.facultyId) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.assignFacultyToLab(facultyForm.labId, facultyForm.facultyId);
      if (res.success) {
        setSuccess('Lab faculty updated successfully.');
        setFacultyDialog(false);
        setFacultyForm({ labId: '', facultyId: '' });
        fetchAll();
      } else {
        setError(res.message || 'Failed to assign faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to assign faculty');
    }
  };

  const handleRemoveFaculty = async (lab) => {
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.removeFacultyFromLab(lab.id);
      if (res.success) {
        setSuccess(`Removed faculty manager from "${lab.name}".`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to remove faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to remove faculty');
    }
  };

  const handleCreateReservation = async () => {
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
      };
      const res = await organizationService.createReservation(payload);
      if (res.success) {
        setSuccess('Class reservation added. Adaptive scheduler will protect this window.');
        setResDialog(false);
        setResForm({ labId: '', startTime: '', endTime: '', description: '', recurring: false, dayOfWeek: 1 });
        fetchAll();
      } else {
        setError(res.message || 'Failed to create reservation');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create reservation');
    }
  };

  const handleDeleteReservation = async (id) => {
    if (!window.confirm('Remove this scheduled reservation?')) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.deleteReservation(id);
      if (res.success) {
        setSuccess('Reservation removed.');
        fetchAll();
      } else {
        setError(res.message || 'Failed to delete reservation');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete reservation');
    }
  };

  const devicesInLab = (labId) =>
    devices.filter((d) => d.labId && d.labId === labId);

  return (
    <AdminLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Labs & Class Schedules
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Organize campus labs, assign compute nodes, and block class timings for the Adaptive Scheduler
          </Typography>
        </Box>
        <Box sx={{ display: 'flex', gap: 1.5, flexWrap: 'wrap' }}>
          <Button
            variant="outlined"
            startIcon={<Computer />}
            onClick={() => setAssignDialog(true)}
            disabled={labs.length === 0 || devices.length === 0}
          >
            Assign Device
          </Button>
          <Button
            variant="outlined"
            startIcon={<Schedule />}
            onClick={() => setResDialog(true)}
            disabled={labs.length === 0}
          >
            Add Class Schedule
          </Button>
          <Button
            variant="contained"
            startIcon={<Add />}
            onClick={() => setLabDialog(true)}
          >
            Add Lab
          </Button>
        </Box>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setSuccess('')}>{success}</Alert>}

      {loading ? (
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 5 }}>
          <CircularProgress />
        </Box>
      ) : (
        <Grid container spacing={3}>
          {/* Labs Table */}
          <Grid item xs={12}>
            <Paper elevation={2} sx={{ p: 2 }}>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 2 }}>
                <MeetingRoom color="primary" />
                <Typography variant="h6">Campus Computer Labs ({labs.length})</Typography>
              </Box>
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell><strong>Name</strong></TableCell>
                      <TableCell><strong>Building / Room</strong></TableCell>
                      <TableCell><strong>Assigned Faculty</strong></TableCell>
                      <TableCell><strong>Assigned Devices</strong></TableCell>
                      <TableCell><strong>Status</strong></TableCell>
                      <TableCell align="right"><strong>Actions</strong></TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {labs.length === 0 ? (
                      <TableRow>
                        <TableCell colSpan={6} align="center">
                          No labs configured yet. Click "Add Lab" to create one.
                        </TableCell>
                      </TableRow>
                    ) : (
                      labs.map((lab) => {
                        const assignedDevices = devicesInLab(lab.id);
                        return (
                        <TableRow key={lab.id}>
                          <TableCell>
                            <Typography fontWeight="medium">{lab.name}</Typography>
                            {(lab.department || lab.description) && (
                              <Typography variant="caption" color="text.secondary">
                                {[lab.department, lab.description].filter(Boolean).join(' • ')}
                              </Typography>
                            )}
                          </TableCell>
                          <TableCell>
                            {[lab.building, lab.room].filter(Boolean).join(' / ') || '—'}
                          </TableCell>
                          <TableCell>
                            {lab.faculty ? (
                              <Chip
                                size="small"
                                color="secondary"
                                label={lab.faculty.fullName || lab.faculty.username}
                                onDelete={() => handleRemoveFaculty(lab)}
                              />
                            ) : (
                              <Button
                                size="small"
                                variant="text"
                                disabled={facultyList.length === 0}
                                onClick={() => {
                                  setFacultyForm({ labId: lab.id, facultyId: '' });
                                  setFacultyDialog(true);
                                }}
                              >
                                + Assign Faculty
                              </Button>
                            )}
                          </TableCell>
                          <TableCell>
                            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.5, alignItems: 'center' }}>
                              {assignedDevices.length === 0 ? (
                                <Chip size="small" label={`0 / ${lab.capacity || '—'} PCs`} variant="outlined" />
                              ) : (
                                assignedDevices.map((d) => (
                                  <Chip
                                    key={d.id}
                                    size="small"
                                    color="primary"
                                    variant="outlined"
                                    label={d.hostname}
                                    onDelete={() => handleUnassignDevice(d)}
                                  />
                                ))
                              )}
                            </Box>
                          </TableCell>
                          <TableCell>
                            <Chip
                              size="small"
                              label={lab.isActive ? 'ACTIVE' : 'INACTIVE'}
                              color={lab.isActive ? 'success' : 'default'}
                            />
                          </TableCell>
                          <TableCell align="right">
                            <IconButton
                              size="small"
                              color="error"
                              title="Delete Lab"
                              onClick={() => handleDeleteLab(lab)}
                            >
                              <Delete />
                            </IconButton>
                          </TableCell>
                        </TableRow>
                        );
                      })
                    )}
                  </TableBody>
                </Table>
              </TableContainer>
            </Paper>
          </Grid>

          {/* Reservations Table */}
          <Grid item xs={12}>
            <Paper elevation={2} sx={{ p: 2 }}>
              <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 2 }}>
                <EventBusy color="warning" />
                <Typography variant="h6">Upcoming Lab Reservations ({reservations.length})</Typography>
              </Box>
              <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
                The scheduler automatically penalizes or avoids labs with upcoming classes starting within 60 minutes.
              </Typography>
              <Divider sx={{ mb: 2 }} />
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell><strong>Lab</strong></TableCell>
                      <TableCell><strong>Description</strong></TableCell>
                      <TableCell><strong>Start Time</strong></TableCell>
                      <TableCell><strong>End Time</strong></TableCell>
                      <TableCell><strong>Recurrence</strong></TableCell>
                      <TableCell align="right"><strong>Actions</strong></TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {reservations.length === 0 ? (
                      <TableRow>
                        <TableCell colSpan={6} align="center">
                          No class schedules reserved. All labs remain open for scheduling.
                        </TableCell>
                      </TableRow>
                    ) : (
                      reservations.map((res) => (
                        <TableRow key={res.id}>
                          <TableCell><strong>{res.labName}</strong></TableCell>
                          <TableCell>{res.description || 'Reserved Class Session'}</TableCell>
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
                              title="Delete Reservation"
                              onClick={() => handleDeleteReservation(res.id)}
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
            </Paper>
          </Grid>
        </Grid>
      )}

      {/* Create Lab Dialog */}
      <Dialog open={labDialog} onClose={() => setLabDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Create Computer Lab</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12}>
              <TextField
                fullWidth
                required
                label="Lab Name"
                placeholder="e.g., AI & ML Lab"
                value={labForm.name}
                onChange={(e) => setLabForm({ ...labForm, name: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                label="Building"
                placeholder="e.g., Block 10"
                value={labForm.building}
                onChange={(e) => setLabForm({ ...labForm, building: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                label="Room"
                placeholder="e.g., 10204"
                value={labForm.room}
                onChange={(e) => setLabForm({ ...labForm, room: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                label="Department"
                placeholder="e.g., SOCS"
                value={labForm.department}
                onChange={(e) => setLabForm({ ...labForm, department: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                type="number"
                label="Capacity (PCs)"
                value={labForm.capacity}
                onChange={(e) => setLabForm({ ...labForm, capacity: e.target.value })}
                inputProps={{ min: 1, max: 500 }}
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                multiline
                minRows={2}
                label="Description (optional)"
                value={labForm.description}
                onChange={(e) => setLabForm({ ...labForm, description: e.target.value })}
              />
            </Grid>
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setLabDialog(false)}>Cancel</Button>
          <Button variant="contained" onClick={handleCreateLab} disabled={!labForm.name.trim()}>
            Create Lab
          </Button>
        </DialogActions>
      </Dialog>

      {/* Assign Device Dialog */}
      <Dialog open={assignDialog} onClose={() => setAssignDialog(false)} maxWidth="xs" fullWidth>
        <DialogTitle>Assign Device to Lab</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                label="Select Lab"
                value={assignForm.labId}
                onChange={(e) => setAssignForm({ ...assignForm, labId: e.target.value })}
              >
                {labs.map((l) => (
                  <MenuItem key={l.id} value={l.id}>
                    {l.name} ({l.building || 'Campus'})
                  </MenuItem>
                ))}
              </TextField>
            </Grid>
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                label="Select Device"
                value={assignForm.deviceId}
                onChange={(e) => setAssignForm({ ...assignForm, deviceId: e.target.value })}
              >
                {devices.map((d) => (
                  <MenuItem key={d.id} value={d.id}>
                    {d.hostname} ({d.labId ? `In: ${d.labName}` : 'Unassigned'})
                  </MenuItem>
                ))}
              </TextField>
            </Grid>
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAssignDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleAssignDevice}
            disabled={!assignForm.labId || !assignForm.deviceId}
          >
            Assign
          </Button>
        </DialogActions>
      </Dialog>

      {/* Assign Faculty Dialog */}
      <Dialog open={facultyDialog} onClose={() => setFacultyDialog(false)} maxWidth="xs" fullWidth>
        <DialogTitle>Assign Lab Faculty</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                label="Select Faculty Member"
                value={facultyForm.facultyId}
                onChange={(e) => setFacultyForm({ ...facultyForm, facultyId: e.target.value })}
              >
                {facultyList.map((f) => (
                  <MenuItem key={f.id} value={f.id}>
                    {f.fullName || f.username} ({f.email})
                  </MenuItem>
                ))}
              </TextField>
            </Grid>
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setFacultyDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleAssignFaculty}
            disabled={!facultyForm.labId || !facultyForm.facultyId}
          >
            Assign Faculty
          </Button>
        </DialogActions>
      </Dialog>

      {/* Create Reservation Dialog */}
      <Dialog open={resDialog} onClose={() => setResDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Add Lab Class Reservation</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                required
                label="Lab"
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
                label="Class / Session Description"
                placeholder="e.g., CS401 Distributed Systems Practical"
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
          <Button onClick={() => setResDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleCreateReservation}
            disabled={!resForm.labId || !resForm.startTime || !resForm.endTime}
          >
            Save Schedule
          </Button>
        </DialogActions>
      </Dialog>
    </AdminLayout>
  );
}

export default Labs;
