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
} from '@mui/material';
import {
  Add,
  Delete,
  MeetingRoom,
  Computer,
  SwapHoriz,
} from '@mui/icons-material';
import AdminLayout from '../../components/AdminLayout';
import { organizationService } from '../../services/organization';

function Labs() {
  const [labs, setLabs] = useState([]);
  const [devices, setDevices] = useState([]);
  const [facultyList, setFacultyList] = useState([]);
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
    facultyId: '',
  });

  // Assign device dialog
  const [assignDialog, setAssignDialog] = useState(false);
  const [assignForm, setAssignForm] = useState({ labId: '', deviceId: '' });

  // Assign / transfer faculty dialog
  const [facultyDialog, setFacultyDialog] = useState(false);
  const [facultyForm, setFacultyForm] = useState({ labId: '', labName: '', currentFaculty: null, facultyId: '' });
  const [confirmTransferOpen, setConfirmTransferOpen] = useState(false);

  useEffect(() => {
    fetchAll();
  }, []);

  const fetchAll = async () => {
    setLoading(true);
    setError('');
    try {
      const [labsRes, devicesRes, facRes] = await Promise.all([
        organizationService.getLabs(),
        organizationService.getDevices(),
        organizationService.getFaculty().catch(() => ({ success: false })),
      ]);
      if (labsRes.success) setLabs(labsRes.data || []);
      if (devicesRes.success) setDevices(devicesRes.data || []);
      if (facRes?.success) setFacultyList(facRes.data || []);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load labs');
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
        facultyId: labForm.facultyId ? Number(labForm.facultyId) : null,
      };
      const res = await organizationService.createLab(payload);
      if (res.success) {
        setSuccess(
          payload.facultyId
            ? `Lab "${payload.name}" created and assigned to faculty.`
            : `Lab "${payload.name}" created without faculty (stays closed for pooling until faculty is assigned).`
        );
        setLabDialog(false);
        setLabForm({
          name: '',
          building: '',
          room: '',
          department: '',
          capacity: 30,
          description: '',
          facultyId: '',
        });
        fetchAll();
      } else {
        setError(res.message || 'Failed to create lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create lab');
    }
  };

  const handleDeleteLab = async (lab) => {
    if (
      !window.confirm(
        `Delete lab "${lab.name}"? This removes it from its faculty manager, deletes its bookings, and unassigns all devices in this lab.`
      )
    ) {
      return;
    }
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.deleteLab(lab.id);
      if (res.success) {
        setSuccess(`Lab "${lab.name}" removed. Devices detached to Unassigned.`);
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

  const handleOpenFacultyModal = (lab) => {
    setFacultyForm({
      labId: lab.id,
      labName: lab.name,
      currentFaculty: lab.faculty || null,
      facultyId: lab.faculty?.id || '',
    });
    setConfirmTransferOpen(false);
    setFacultyDialog(true);
  };

  const executeTransferFaculty = async () => {
    if (!facultyForm.labId || !facultyForm.facultyId) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.assignFacultyToLab(facultyForm.labId, facultyForm.facultyId);
      if (res.success) {
        setSuccess(`Updated faculty manager for "${facultyForm.labName}". Existing schedules were preserved.`);
        setConfirmTransferOpen(false);
        setFacultyDialog(false);
        setFacultyForm({ labId: '', labName: '', currentFaculty: null, facultyId: '' });
        fetchAll();
      } else {
        setError(res.message || 'Failed to transfer lab faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to transfer lab faculty');
    }
  };

  const handleTransferFaculty = async () => {
    if (!facultyForm.labId || !facultyForm.facultyId) return;
    if (
      facultyForm.currentFaculty &&
      String(facultyForm.currentFaculty.id) !== String(facultyForm.facultyId)
    ) {
      setConfirmTransferOpen(true);
      return;
    }
    await executeTransferFaculty();
  };

  const handleRemoveFaculty = async (lab) => {
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.removeFacultyFromLab(lab.id);
      if (res.success) {
        setSuccess(`Removed faculty from "${lab.name}". This lab is now closed until reassigned to a faculty member.`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to remove faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to remove faculty');
    }
  };

  const devicesInLab = (labId) =>
    devices.filter((d) => d.labId && d.labId === labId);

  return (
    <AdminLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Labs
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Create labs assigned to faculty, transfer labs between faculty, and group compute devices. Labs without faculty remain closed.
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
                  <TableCell><strong>Pooling Status</strong></TableCell>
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
                    const hasFaculty = Boolean(lab.faculty);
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
                          <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, flexWrap: 'wrap' }}>
                            {hasFaculty ? (
                              <Chip
                                size="small"
                                color="secondary"
                                label={lab.faculty.fullName || lab.faculty.username}
                                onDelete={() => handleRemoveFaculty(lab)}
                              />
                            ) : (
                              <Chip size="small" color="error" variant="outlined" label="None (Closed)" />
                            )}
                            <Button
                              size="small"
                              variant="text"
                              startIcon={<SwapHoriz fontSize="small" />}
                              disabled={facultyList.length === 0}
                              onClick={() => handleOpenFacultyModal(lab)}
                            >
                              {hasFaculty ? 'Transfer' : 'Assign'}
                            </Button>
                          </Box>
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
                          {!hasFaculty ? (
                            <Chip size="small" color="error" label="CLOSED (No Faculty)" />
                          ) : lab.isActive ? (
                            <Chip size="small" color="success" label="OPEN (Managed)" />
                          ) : (
                            <Chip size="small" label="INACTIVE" />
                          )}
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
            <Grid item xs={12}>
              <TextField
                select
                fullWidth
                label="Assign Managing Lab Faculty (optional)"
                value={labForm.facultyId}
                onChange={(e) => setLabForm({ ...labForm, facultyId: e.target.value })}
                helperText="Labs without a faculty remain closed (devices inside them cannot be used for resource pooling until assigned)."
              >
                <MenuItem value="">None (Keep Lab Closed / Unassigned)</MenuItem>
                {facultyList.map((f) => (
                  <MenuItem key={f.id} value={f.id}>
                    {f.fullName || f.username} ({f.email})
                  </MenuItem>
                ))}
              </TextField>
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
          <Button
            variant="contained"
            onClick={handleCreateLab}
            disabled={!labForm.name.trim()}
          >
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
                    {l.name} ({l.faculty ? `Faculty: ${l.faculty.fullName || l.faculty.username}` : 'Closed - No Faculty'})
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

      {/* Assign / Transfer Faculty Dialog */}
      <Dialog open={facultyDialog} onClose={() => setFacultyDialog(false)} maxWidth="xs" fullWidth>
        <DialogTitle>Transfer / Assign Faculty for {facultyForm.labName}</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Only the selected lab faculty will be able to manage timetable bookings for this lab.
          </Typography>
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
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setFacultyDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleTransferFaculty}
            disabled={!facultyForm.labId || !facultyForm.facultyId}
          >
            Save Assignment
          </Button>
        </DialogActions>
      </Dialog>

      {/* Confirm Transfer Dialog */}
      <Dialog
        open={confirmTransferOpen}
        onClose={() => setConfirmTransferOpen(false)}
        maxWidth="xs"
        fullWidth
      >
        <DialogTitle>Confirm Lab Transfer</DialogTitle>
        <DialogContent>
          <Alert severity="warning" sx={{ mb: 2 }}>
            <strong>{facultyForm.labName}</strong> is currently assigned to{' '}
            <strong>
              {facultyForm.currentFaculty?.fullName || facultyForm.currentFaculty?.username}
            </strong>
            .
          </Alert>
          <Typography variant="body2">
            Transfer this lab to{' '}
            <strong>
              {(() => {
                const f = facultyList.find((item) => String(item.id) === String(facultyForm.facultyId));
                return f ? f.fullName || f.username : 'selected faculty';
              })()}
            </strong>
            ? Existing lab schedules will remain preserved.
          </Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmTransferOpen(false)}>Cancel</Button>
          <Button variant="contained" color="warning" onClick={executeTransferFaculty}>
            Confirm Transfer
          </Button>
        </DialogActions>
      </Dialog>
    </AdminLayout>
  );
}

export default Labs;
