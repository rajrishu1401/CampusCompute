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
  Grid,
  IconButton,
  MenuItem,
} from '@mui/material';
import { Add, Upload, Delete, MeetingRoom, ContentCopy } from '@mui/icons-material';
import AdminLayout from '../../components/AdminLayout';
import { organizationService } from '../../services/organization';

function Faculty() {
  const [faculty, setFaculty] = useState([]);
  const [labs, setLabs] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  // Single create dialog
  const [createDialog, setCreateDialog] = useState(false);
  const [createForm, setCreateForm] = useState({
    facultyId: '',
    email: '',
    fullName: '',
    department: '',
    password: '',
  });
  const [saving, setSaving] = useState(false);

  // Bulk CSV dialog
  const [uploadDialog, setUploadDialog] = useState(false);
  const [csvData, setCsvData] = useState('');

  // Created passwords popup
  const [passwordDialog, setPasswordDialog] = useState(false);
  const [createdCredentials, setCreatedCredentials] = useState([]);
  const [skippedReasons, setSkippedReasons] = useState([]);

  // Assign lab dialog
  const [assignDialog, setAssignDialog] = useState(false);
  const [selectedFaculty, setSelectedFaculty] = useState(null);
  const [selectedLabId, setSelectedLabId] = useState('');
  const [confirmTransferLab, setConfirmTransferLab] = useState(null);

  useEffect(() => {
    fetchAll();
  }, []);

  const fetchAll = async () => {
    setLoading(true);
    try {
      const [facRes, labsRes] = await Promise.all([
        organizationService.getFaculty(),
        organizationService.getLabs(),
      ]);
      if (facRes.success) setFaculty(facRes.data || []);
      if (labsRes.success) setLabs(labsRes.data || []);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load lab faculty');
    } finally {
      setLoading(false);
    }
  };

  const handleCreateFaculty = async () => {
    setSaving(true);
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.createFaculty(createForm);
      if (res.success) {
        setCreateDialog(false);
        setCreateForm({ facultyId: '', email: '', fullName: '', department: '', password: '' });
        setCreatedCredentials([res.data]);
        setSkippedReasons([]);
        setPasswordDialog(true);
        fetchAll();
      } else {
        setError(res.message || 'Failed to create faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create faculty');
    } finally {
      setSaving(false);
    }
  };

  const handleBulkUpload = async () => {
    setSaving(true);
    setError('');
    setSkippedReasons([]);
    try {
      const rows = csvData
        .split('\n')
        .map((line) => line.trim())
        .filter((line) => line.length > 0 && !line.toLowerCase().startsWith('faculty_id'))
        .map((line) => {
          const [studentId, email, fullName, department] = line.split(',').map((s) => s.trim());
          return { studentId, email, fullName: fullName || studentId, department: department || '' };
        })
        .filter((r) => r.studentId && r.email);

      if (rows.length === 0) {
        setError('No valid rows found. Format: faculty_id, email, full_name, department');
        setSaving(false);
        return;
      }

      const res = await organizationService.uploadFaculty({ students: rows });
      if (res.success) {
        setUploadDialog(false);
        setCsvData('');
        setCreatedCredentials(res.data?.faculty || []);
        setSkippedReasons(res.data?.skipped || []);
        setPasswordDialog(true);
        fetchAll();
      } else {
        setError(res.message || 'Bulk upload failed');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to upload faculty CSV');
    } finally {
      setSaving(false);
    }
  };

  const handleOpenAssignLab = (fac) => {
    setSelectedFaculty(fac);
    setSelectedLabId('');
    setConfirmTransferLab(null);
    setAssignDialog(true);
  };

  const executeAssignLab = async (chosenLab) => {
    if (!selectedFaculty || !chosenLab) return;
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.assignFacultyToLab(chosenLab.id, selectedFaculty.id);
      if (res.success) {
        const prevName = chosenLab.faculty ? (chosenLab.faculty.fullName || chosenLab.faculty.username) : null;
        setSuccess(
          prevName
            ? `Transferred "${chosenLab.name}" from ${prevName} to ${selectedFaculty.fullName || selectedFaculty.username}. Existing schedules were preserved.`
            : `Assigned "${chosenLab.name}" to ${selectedFaculty.fullName || selectedFaculty.username}.`
        );
        setConfirmTransferLab(null);
        setAssignDialog(false);
        fetchAll();
      } else {
        setError(res.message || 'Failed to assign lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to assign lab');
    }
  };

  const handleAssignLab = async () => {
    if (!selectedFaculty || !selectedLabId) return;
    const chosenLab = labs.find((l) => String(l.id) === String(selectedLabId));
    if (!chosenLab) return;

    if (chosenLab.faculty && chosenLab.faculty.id !== selectedFaculty.id) {
      setConfirmTransferLab(chosenLab);
      return;
    }

    await executeAssignLab(chosenLab);
  };

  const handleUnassignLab = async (labId, labName, facName) => {
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.removeFacultyFromLab(labId);
      if (res.success) {
        setSuccess(`Removed "${labName}" from ${facName}.`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to unassign lab');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to unassign lab');
    }
  };

  const handleDeleteFaculty = async (fac) => {
    if (!window.confirm(`Delete faculty "${fac.fullName || fac.username}"? Any labs assigned to them will become unassigned.`)) {
      return;
    }
    setError('');
    setSuccess('');
    try {
      const res = await organizationService.deleteFaculty(fac.id);
      if (res.success) {
        setSuccess(`Faculty "${fac.fullName || fac.username}" deleted.`);
        fetchAll();
      } else {
        setError(res.message || 'Failed to delete faculty');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete faculty');
    }
  };

  return (
    <AdminLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" fontWeight="bold">
            Lab Faculty
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Create lab faculty accounts and assign or reassign campus labs to manage class schedules
          </Typography>
        </Box>
        <Box sx={{ display: 'flex', gap: 1.5, flexWrap: 'wrap' }}>
          <Button variant="outlined" startIcon={<Upload />} onClick={() => setUploadDialog(true)}>
            Bulk CSV Upload
          </Button>
          <Button variant="contained" startIcon={<Add />} onClick={() => setCreateDialog(true)}>
            Add Lab Faculty
          </Button>
        </Box>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }} onClose={() => setError('')}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setSuccess('')}>{success}</Alert>}

      {loading ? (
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
          <CircularProgress />
        </Box>
      ) : (
        <TableContainer component={Paper}>
          <Table>
            <TableHead>
              <TableRow>
                <TableCell><strong>Username / ID</strong></TableCell>
                <TableCell><strong>Name</strong></TableCell>
                <TableCell><strong>Email</strong></TableCell>
                <TableCell><strong>Department</strong></TableCell>
                <TableCell><strong>Assigned Labs</strong></TableCell>
                <TableCell><strong>Status</strong></TableCell>
                <TableCell align="right"><strong>Actions</strong></TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {faculty.length === 0 ? (
                <TableRow>
                  <TableCell colSpan={7} align="center">
                    No lab faculty accounts yet. Click "Add Lab Faculty" to create one.
                  </TableCell>
                </TableRow>
              ) : (
                faculty.map((f) => (
                  <TableRow key={f.id} hover>
                    <TableCell sx={{ fontWeight: 'medium' }}>{f.username}</TableCell>
                    <TableCell>{f.fullName || '—'}</TableCell>
                    <TableCell>{f.email}</TableCell>
                    <TableCell>{f.department || '—'}</TableCell>
                    <TableCell>
                      <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
                        {(!f.assignedLabs || f.assignedLabs.length === 0) ? (
                          <Chip size="small" label="No labs assigned" variant="outlined" />
                        ) : (
                          f.assignedLabs.map((lab) => (
                            <Chip
                              key={lab.id}
                              size="small"
                              color="primary"
                              label={lab.name}
                              onDelete={() => handleUnassignLab(lab.id, lab.name, f.fullName || f.username)}
                            />
                          ))
                        )}
                      </Box>
                    </TableCell>
                    <TableCell>
                      <Chip
                        size="small"
                        label={f.approved ? 'Active' : 'Pending 1st Login'}
                        color={f.approved ? 'success' : 'warning'}
                      />
                    </TableCell>
                    <TableCell align="right">
                      <Button
                        size="small"
                        variant="outlined"
                        startIcon={<MeetingRoom />}
                        onClick={() => handleOpenAssignLab(f)}
                        disabled={labs.length === 0}
                        sx={{ mr: 1 }}
                      >
                        Assign Lab
                      </Button>
                      <IconButton
                        size="small"
                        color="error"
                        title="Delete Faculty"
                        onClick={() => handleDeleteFaculty(f)}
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
      )}

      {/* Create Single Faculty Dialog */}
      <Dialog open={createDialog} onClose={() => setCreateDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Create Lab Faculty Account</DialogTitle>
        <DialogContent>
          <Grid container spacing={2} sx={{ mt: 0.5 }}>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                required
                label="Faculty ID / Username"
                placeholder="e.g., FAC101"
                value={createForm.facultyId}
                onChange={(e) => setCreateForm({ ...createForm, facultyId: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                required
                label="Full Name"
                placeholder="e.g., Dr. Sharma"
                value={createForm.fullName}
                onChange={(e) => setCreateForm({ ...createForm, fullName: e.target.value })}
              />
            </Grid>
            <Grid item xs={12}>
              <TextField
                fullWidth
                required
                label="Email"
                placeholder="sharma@university.edu"
                value={createForm.email}
                onChange={(e) => setCreateForm({ ...createForm, email: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                label="Department"
                placeholder="e.g., SOCS"
                value={createForm.department}
                onChange={(e) => setCreateForm({ ...createForm, department: e.target.value })}
              />
            </Grid>
            <Grid item xs={12} sm={6}>
              <TextField
                fullWidth
                label="Initial Password (optional)"
                placeholder="Leave blank to auto-generate"
                value={createForm.password}
                onChange={(e) => setCreateForm({ ...createForm, password: e.target.value })}
              />
            </Grid>
          </Grid>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setCreateDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleCreateFaculty}
            disabled={saving || !createForm.facultyId.trim() || !createForm.email.trim()}
          >
            {saving ? 'Creating...' : 'Create Faculty'}
          </Button>
        </DialogActions>
      </Dialog>

      {/* Bulk Upload CSV Dialog */}
      <Dialog open={uploadDialog} onClose={() => setUploadDialog(false)} maxWidth="sm" fullWidth>
        <DialogTitle>Bulk Upload Lab Faculty (CSV)</DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
            Format: <code>faculty_id, email, full_name, department</code> (one per line)
          </Typography>
          <TextField
            fullWidth
            multiline
            rows={7}
            placeholder={"faculty_id, email, full_name, department\nFAC101, alice@upes.ac.in, Dr. Alice, SOCS\nFAC102, bob@upes.ac.in, Prof. Bob, ECE"}
            value={csvData}
            onChange={(e) => setCsvData(e.target.value)}
          />
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setUploadDialog(false)}>Cancel</Button>
          <Button variant="contained" onClick={handleBulkUpload} disabled={saving || !csvData.trim()}>
            {saving ? 'Uploading...' : 'Upload'}
          </Button>
        </DialogActions>
      </Dialog>

      {/* Assign Lab Dialog */}
      <Dialog open={assignDialog} onClose={() => setAssignDialog(false)} maxWidth="xs" fullWidth>
        <DialogTitle>
          Assign Lab to {selectedFaculty?.fullName || selectedFaculty?.username}
        </DialogTitle>
        <DialogContent>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            Choose an unassigned lab to assign directly, or choose a lab managed by another faculty to transfer it. Existing lab schedules remain preserved.
          </Typography>
          {labs.filter((l) => !l.faculty || l.faculty.id !== selectedFaculty?.id).length === 0 ? (
            <Alert severity="info">
              All existing labs are already assigned to this faculty member.
            </Alert>
          ) : (
            <TextField
              select
              fullWidth
              label="Select Lab"
              value={selectedLabId}
              onChange={(e) => setSelectedLabId(e.target.value)}
            >
              {labs
                .filter((l) => !l.faculty || l.faculty.id !== selectedFaculty?.id)
                .map((l) => (
                  <MenuItem key={l.id} value={l.id}>
                    {l.name}{' '}
                    {l.faculty
                      ? `(Currently: ${l.faculty.fullName || l.faculty.username} — will transfer)`
                      : '(Unassigned)'}
                  </MenuItem>
                ))}
            </TextField>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAssignDialog(false)}>Cancel</Button>
          <Button
            variant="contained"
            onClick={handleAssignLab}
            disabled={
              !selectedLabId ||
              labs.filter((l) => !l.faculty || l.faculty.id !== selectedFaculty?.id).length === 0
            }
          >
            Assign Lab
          </Button>
        </DialogActions>
      </Dialog>

      {/* Confirm Transfer Dialog */}
      <Dialog
        open={Boolean(confirmTransferLab)}
        onClose={() => setConfirmTransferLab(null)}
        maxWidth="xs"
        fullWidth
      >
        <DialogTitle>Confirm Lab Transfer</DialogTitle>
        <DialogContent>
          <Alert severity="warning" sx={{ mb: 2 }}>
            <strong>{confirmTransferLab?.name}</strong> is currently assigned to{' '}
            <strong>
              {confirmTransferLab?.faculty?.fullName || confirmTransferLab?.faculty?.username}
            </strong>
            .
          </Alert>
          <Typography variant="body2">
            Transfer this lab to{' '}
            <strong>{selectedFaculty?.fullName || selectedFaculty?.username}</strong>?
          </Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
            Existing timetable schedules for this lab will be preserved and automatically transferred.
          </Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmTransferLab(null)}>Cancel</Button>
          <Button
            variant="contained"
            color="warning"
            onClick={() => executeAssignLab(confirmTransferLab)}
          >
            Confirm Transfer
          </Button>
        </DialogActions>
      </Dialog>

      {/* Credentials Summary Dialog */}
      <Dialog open={passwordDialog} onClose={() => setPasswordDialog(false)} maxWidth="md" fullWidth>
        <DialogTitle>Faculty Credentials Created</DialogTitle>
        <DialogContent>
          <Alert severity="info" sx={{ mb: 2 }}>
            Share these login credentials with your lab faculty. They can sign in immediately on the Login page.
          </Alert>
          {skippedReasons.length > 0 && (
            <Alert severity="warning" sx={{ mb: 2 }}>
              Skipped: {skippedReasons.join('; ')}
            </Alert>
          )}
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell><strong>Username / ID</strong></TableCell>
                <TableCell><strong>Email</strong></TableCell>
                <TableCell><strong>Password</strong></TableCell>
                <TableCell align="right"><strong>Copy</strong></TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {createdCredentials.map((c, i) => (
                <TableRow key={i}>
                  <TableCell>{c.username}</TableCell>
                  <TableCell>{c.email}</TableCell>
                  <TableCell><code>{c.temporaryPassword}</code></TableCell>
                  <TableCell align="right">
                    <IconButton
                      size="small"
                      onClick={() => navigator.clipboard.writeText(`${c.username} / ${c.temporaryPassword}`)}
                    >
                      <ContentCopy fontSize="small" />
                    </IconButton>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </DialogContent>
        <DialogActions>
          <Button variant="contained" onClick={() => setPasswordDialog(false)}>Done</Button>
        </DialogActions>
      </Dialog>
    </AdminLayout>
  );
}

export default Faculty;
