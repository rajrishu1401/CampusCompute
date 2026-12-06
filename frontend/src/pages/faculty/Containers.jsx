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
  IconButton,
  Tooltip,
  ButtonGroup,
  Card,
  CardContent,
  Grid,
} from '@mui/material';
import {
  Stop,
  Delete,
  Refresh,
  CloudQueue,
} from '@mui/icons-material';
import FacultyLayout from '../../components/FacultyLayout';
import { facultyService } from '../../services/faculty';

function Containers() {
  const [containers, setContainers] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [actionLoading, setActionLoading] = useState(null);

  // Delete dialog state
  const [deleteDialog, setDeleteDialog] = useState(false);
  const [containerToDelete, setContainerToDelete] = useState(null);
  const [deleting, setDeleting] = useState(false);

  useEffect(() => {
    fetchContainers();
  }, []);

  const fetchContainers = async (showLoading = true) => {
    if (showLoading) setLoading(true);
    setError('');
    try {
      const response = await facultyService.getContainers();
      if (response.success) {
        setContainers(response.data || []);
      } else {
        setError('Failed to load lab containers');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load lab containers');
    } finally {
      if (showLoading) setLoading(false);
    }
  };

  const handleStopContainer = async (container) => {
    setActionLoading(container.id);
    setError('');
    setSuccess('');
    try {
      const response = await facultyService.stopContainer(container.id);
      if (response.success) {
        setSuccess(`Container "${container.containerName || container.id}" stopping...`);
        fetchContainers(false);
        setTimeout(() => fetchContainers(false), 4000);
      } else {
        setError(response.message || 'Failed to stop container');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to stop container');
    } finally {
      setActionLoading(null);
    }
  };

  const handleDeleteClick = (container) => {
    setContainerToDelete(container);
    setDeleteDialog(true);
    setError('');
    setSuccess('');
  };

  const handleConfirmDelete = async () => {
    if (!containerToDelete) return;
    setDeleting(true);
    setError('');
    setSuccess('');
    try {
      const response = await facultyService.deleteContainer(containerToDelete.id);
      if (response.success) {
        setSuccess(`Container "${containerToDelete.containerName || containerToDelete.id}" was deleted.`);
        setDeleteDialog(false);
        setContainerToDelete(null);
        fetchContainers(false);
      } else {
        setError(response.message || 'Failed to delete container');
      }
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to delete container');
    } finally {
      setDeleting(false);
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
      DELETED: 'default',
    };
    return colors[status] || 'default';
  };

  const filteredContainers = containers.filter((c) => {
    if (statusFilter === 'ALL') return true;
    if (statusFilter === 'RUNNING') return c.status === 'RUNNING';
    if (statusFilter === 'STOPPED') return c.status === 'STOPPED' || c.status === 'DELETED';
    return c.status === statusFilter;
  });

  const totalRunning = containers.filter((c) => c.status === 'RUNNING').length;
  const totalStopped = containers.filter((c) => c.status === 'STOPPED' || c.status === 'DELETED').length;

  if (loading) {
    return (
      <FacultyLayout>
        <Box sx={{ display: 'flex', justifyContent: 'center', mt: 4 }}>
          <CircularProgress />
        </Box>
      </FacultyLayout>
    );
  }

  return (
    <FacultyLayout>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', mb: 3, flexWrap: 'wrap', gap: 2 }}>
        <Box>
          <Typography variant="h4" gutterBottom fontWeight="bold">
            Lab Containers
          </Typography>
          <Typography variant="body1" color="text.secondary">
            Monitor, stop, or remove student containers running on devices inside your assigned labs
          </Typography>
        </Box>
        <Button
          variant="outlined"
          startIcon={<Refresh />}
          onClick={() => fetchContainers(true)}
        >
          Refresh
        </Button>
      </Box>

      {/* Overview Cards */}
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Grid item xs={12} sm={4}>
          <Card elevation={2}>
            <CardContent sx={{ pb: 2 }}>
              <Typography variant="subtitle2" color="text.secondary">
                Total Lab Containers
              </Typography>
              <Typography variant="h4" fontWeight="bold">
                {containers.length}
              </Typography>
            </CardContent>
          </Card>
        </Grid>
        <Grid item xs={12} sm={4}>
          <Card elevation={2}>
            <CardContent sx={{ pb: 2 }}>
              <Typography variant="subtitle2" color="success.main">
                Running Containers
              </Typography>
              <Typography variant="h4" fontWeight="bold" color="success.main">
                {totalRunning}
              </Typography>
            </CardContent>
          </Card>
        </Grid>
        <Grid item xs={12} sm={4}>
          <Card elevation={2}>
            <CardContent sx={{ pb: 2 }}>
              <Typography variant="subtitle2" color="text.secondary">
                Stopped / Inactive
              </Typography>
              <Typography variant="h4" fontWeight="bold" color="text.secondary">
                {totalStopped}
              </Typography>
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      {/* Filter Tabs */}
      <Box sx={{ mb: 2 }}>
        <ButtonGroup size="small" variant="outlined">
          <Button
            variant={statusFilter === 'ALL' ? 'contained' : 'outlined'}
            onClick={() => setStatusFilter('ALL')}
          >
            All ({containers.length})
          </Button>
          <Button
            variant={statusFilter === 'RUNNING' ? 'contained' : 'outlined'}
            onClick={() => setStatusFilter('RUNNING')}
            color="success"
          >
            Running ({totalRunning})
          </Button>
          <Button
            variant={statusFilter === 'STOPPED' ? 'contained' : 'outlined'}
            onClick={() => setStatusFilter('STOPPED')}
          >
            Stopped ({totalStopped})
          </Button>
        </ButtonGroup>
      </Box>

      {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
      {success && <Alert severity="success" sx={{ mb: 2 }} onClose={() => setSuccess('')}>{success}</Alert>}

      <TableContainer component={Paper}>
        <Table>
          <TableHead>
            <TableRow>
              <TableCell><strong>Container</strong></TableCell>
              <TableCell><strong>Student</strong></TableCell>
              <TableCell><strong>Lab & Device</strong></TableCell>
              <TableCell><strong>Image</strong></TableCell>
              <TableCell><strong>Specs</strong></TableCell>
              <TableCell><strong>Status</strong></TableCell>
              <TableCell><strong>Created</strong></TableCell>
              <TableCell align="center"><strong>Actions</strong></TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {filteredContainers.length === 0 ? (
              <TableRow>
                <TableCell colSpan={8} align="center">
                  <Typography variant="body2" color="text.secondary" sx={{ py: 3 }}>
                    No containers found on devices in your assigned labs.
                  </Typography>
                </TableCell>
              </TableRow>
            ) : (
              filteredContainers.map((container) => {
                const ramGb = container.allocatedRamBytes
                  ? (container.allocatedRamBytes / (1024 * 1024 * 1024)).toFixed(1)
                  : '-';
                const isRunning = container.status === 'RUNNING';
                const isActionLoading = actionLoading === container.id;

                return (
                  <TableRow key={container.id} hover>
                    <TableCell>
                      <Typography variant="body2" fontWeight="bold">
                        {container.containerName || `container-${container.id}`}
                      </Typography>
                      {container.containerId && (
                        <Typography variant="caption" color="text.secondary" sx={{ fontFamily: 'monospace' }}>
                          {container.containerId.substring(0, 12)}
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell>
                      <Typography variant="body2">
                        {container.user?.fullName || container.user?.username || 'Unknown'}
                      </Typography>
                      {container.user?.sapId && (
                        <Typography variant="caption" color="text.secondary">
                          SAP: {container.user.sapId}
                        </Typography>
                      )}
                    </TableCell>
                    <TableCell>
                      <Box sx={{ display: 'flex', flexDirection: 'column', gap: 0.5, alignItems: 'flex-start' }}>
                        {container.device?.labName && (
                          <Chip label={container.device.labName} size="small" color="primary" variant="outlined" />
                        )}
                        <Typography variant="caption" color="text.secondary">
                          {container.device?.hostname || 'Unassigned'}
                        </Typography>
                      </Box>
                    </TableCell>
                    <TableCell>
                      <Chip label={container.image} size="small" variant="outlined" />
                    </TableCell>
                    <TableCell>
                      {container.allocatedCpuCores} cores / {ramGb} GB
                    </TableCell>
                    <TableCell>
                      <Chip
                        label={container.status}
                        color={getStatusColor(container.status)}
                        size="small"
                      />
                    </TableCell>
                    <TableCell>
                      <Typography variant="caption">
                        {container.createdAt ? new Date(container.createdAt).toLocaleString() : '-'}
                      </Typography>
                    </TableCell>
                    <TableCell align="center">
                      <Box sx={{ display: 'flex', justifyContent: 'center', gap: 1 }}>
                        {isRunning && (
                          <Tooltip title="Stop Container">
                            <span>
                              <IconButton
                                color="warning"
                                size="small"
                                onClick={() => handleStopContainer(container)}
                                disabled={isActionLoading}
                              >
                                {isActionLoading ? (
                                  <CircularProgress size={18} color="inherit" />
                                ) : (
                                  <Stop fontSize="small" />
                                )}
                              </IconButton>
                            </span>
                          </Tooltip>
                        )}
                        <Tooltip title="Delete Container">
                          <span>
                            <IconButton
                              color="error"
                              size="small"
                              onClick={() => handleDeleteClick(container)}
                              disabled={isActionLoading}
                            >
                              <Delete fontSize="small" />
                            </IconButton>
                          </span>
                        </Tooltip>
                      </Box>
                    </TableCell>
                  </TableRow>
                );
              })
            )}
          </TableBody>
        </Table>
      </TableContainer>

      {/* Delete Confirmation Dialog */}
      <Dialog
        open={deleteDialog}
        onClose={() => !deleting && setDeleteDialog(false)}
        maxWidth="xs"
        fullWidth
      >
        <DialogTitle sx={{ fontWeight: 'bold', color: 'error.main' }}>
          Delete Lab Container
        </DialogTitle>
        <DialogContent>
          <Typography variant="body1" sx={{ mb: 1 }}>
            Are you sure you want to delete container{' '}
            <strong>{containerToDelete?.containerName || `#${containerToDelete?.id}`}</strong>?
          </Typography>
          <Typography variant="body2" color="text.secondary">
            Owned by <strong>{containerToDelete?.user?.fullName || containerToDelete?.user?.username}</strong> on{' '}
            <strong>{containerToDelete?.device?.hostname}</strong> ({containerToDelete?.device?.labName}).
            Deleting it will stop execution and remove it from the lab host.
          </Typography>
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
            {deleting ? 'Deleting...' : 'Delete Container'}
          </Button>
        </DialogActions>
      </Dialog>
    </FacultyLayout>
  );
}

export default Containers;
