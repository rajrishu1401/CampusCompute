"""
CampusCompute Agent - Core Logic

Manages containers and communicates with broker
"""

import asyncio
import json
import logging
from datetime import datetime
from typing import Dict, Any, Optional

from config import Config
from docker_manager import DockerManager
from system_monitor import SystemMonitor
from websocket_client import BrokerWebSocketClient
from terminal_manager import TerminalManager
from tunnel_manager import TunnelManager
from version import AGENT_VERSION
import updater

logger = logging.getLogger(__name__)


class CampusComputeAgent:
    """Main agent class"""
    
    def __init__(self, config: Config):
        self.config = config
        self.running = False
        
        # Initialize managers
        self.docker_manager = DockerManager(config.docker_socket)
        self.system_monitor = SystemMonitor()
        self.terminal_manager = TerminalManager(self.docker_manager.client)
        self.tunnel_manager = TunnelManager(self.docker_manager)
        
        # WebSocket client
        self.ws_client = None
        
        # Containers managed by this agent
        self.containers: Dict[str, Dict[str, Any]] = {}
        
        # Tasks
        self.heartbeat_task = None
        self.metrics_task = None
        self.container_check_task = None
        self.docker_watchdog_task = None
        self.update_check_task = None
        self._update_lock = asyncio.Lock()
    
    async def start(self):
        """Start the agent"""
        self.running = True
        logger.info("Starting CampusCompute Agent...")
        
        # Get initial system info
        metrics = self.system_monitor.get_all_metrics()
        logger.info(f"System: {metrics['system']['platform']} {metrics['system']['platform_release']}")
        logger.info(f"CPU: {metrics['cpu']['total_cores']} cores")
        logger.info(f"RAM: {metrics['memory']['total_bytes'] / (1024**3):.2f} GB")
        logger.info(f"Docker: {self.docker_manager.get_docker_version()}")
        
        # Initialize WebSocket client
        broker_url = self.config.get('broker.url', 'ws://localhost:8081/ws/agent')
        device_id = self.config.get('device.device_id') or self.config.get('device.id')
        enrollment_token = self.config.enrollment_token
        organization_id = self.config.organization_id
        lab_name = self.config.lab_name
        
        if not device_id:
            logger.error("Device ID not configured! Please set device.device_id in config.yaml")
            return
        
        if not lab_name:
            logger.error("Lab name not configured! Please set device.lab_name in config.yaml")
            return
        
        logger.info(f"Connecting to broker: {broker_url} (Device ID: {device_id})")
        logger.info(f"Lab: {lab_name}")
        
        if enrollment_token:
            logger.info("Enrollment token found - Will register device on first connection")
        
        if organization_id:
            logger.info(f"Organization ID: {organization_id}")
        
        self.ws_client = BrokerWebSocketClient(
            broker_url=broker_url,
            device_id=device_id,
            message_handler=self._handle_broker_message,
            enrollment_token=enrollment_token,
            organization_id=organization_id,
            on_deregistered=self._on_device_removed,
            device_secret=self.config.device_secret,
            on_credentials_issued=self.config.save_credentials
        )
        
        # Start background tasks
        self.heartbeat_task = asyncio.create_task(self._heartbeat_loop())
        self.metrics_task = asyncio.create_task(self._metrics_loop())
        self.container_check_task = asyncio.create_task(self._container_check_loop())
        self.docker_watchdog_task = asyncio.create_task(self._docker_watchdog_loop())
        self.update_check_task = asyncio.create_task(self._update_check_loop())
        
        # Connect to broker (this will run in background and auto-reconnect)
        asyncio.create_task(self.ws_client.connect())
        
        logger.info("[SUCCESS] Agent started successfully")
    
    async def _handle_broker_message(self, message_type: str, payload: Dict[str, Any], 
                                     request_id: Optional[str]) -> Optional[Dict[str, Any]]:
        """
        Handle messages from broker
        
        Args:
            message_type: Type of message
            payload: Message payload
            request_id: Request ID for tracking
            
        Returns:
            Response dict with type, payload, and optional error
        """
        logger.info(f"Handling broker message: {message_type}")
        
        try:
            if message_type == 'CREATE_CONTAINER':
                result = await self.handle_create_container(payload)
                
                if result['success']:
                    return {
                        'type': 'CONTAINER_CREATED',
                        'payload': {
                            'container_id': result['container_id'],
                            'status': 'running',
                            'port_mappings': result.get('port_mappings', {}),
                        }
                    }
                else:
                    return {
                        'type': 'CONTAINER_FAILED',
                        'payload': {},
                        'error': result.get('error', 'Unknown error')
                    }
            
            elif message_type == 'STOP_CONTAINER':
                result = await self.handle_stop_container(payload)
                return {
                    'type': 'CONTAINER_STOPPED',
                    'payload': result
                }
            
            elif message_type == 'DELETE_CONTAINER':
                result = await self.handle_delete_container(payload)
                return {
                    'type': 'CONTAINER_DELETED',
                    'payload': result
                }
            
            elif message_type == 'RESTART_CONTAINER':
                result = await self.handle_restart_container(payload)
                
                if result['success']:
                    return {
                        'type': 'CONTAINER_RESTARTED',
                        'payload': {
                            'container_id': result['container_id'],
                            'status': 'running',
                            'port_mappings': result.get('port_mappings', {}),
                        }
                    }
                else:
                    return {
                        'type': 'CONTAINER_RESTART_FAILED',
                        'payload': {},
                        'error': result.get('error', 'Unknown error')
                    }
            
            elif message_type == 'TERMINAL_ATTACH':
                result = await self.handle_terminal_attach(payload)
                return None  # Terminal outputs sent separately
            
            elif message_type == 'TERMINAL_DETACH':
                result = await self.handle_terminal_detach(payload)
                return None
            
            elif message_type == 'TERMINAL_INPUT':
                result = await self.handle_terminal_input(payload)
                return None
            
            elif message_type == 'TERMINAL_RESIZE':
                result = await self.handle_terminal_resize(payload)
                return None

            elif message_type == 'EXPOSE_PORT':
                asyncio.create_task(self._handle_expose_port(request_id, payload))
                return None

            elif message_type == 'CLOSE_PORT_TUNNEL':
                cid = payload.get('container_id')
                port = payload.get('container_port')
                if cid and port:
                    asyncio.create_task(self.tunnel_manager.stop_http_tunnel(cid, int(port)))
                return None

            elif message_type == 'TUNNEL_OPEN':
                asyncio.create_task(self._handle_tunnel_open(request_id, payload))
                return None

            elif message_type == 'TUNNEL_DATA':
                tid = (payload or {}).get('tunnel_id') or request_id
                data_b64 = (payload or {}).get('data')
                if tid and data_b64:
                    await self.tunnel_manager.send_tcp_data(tid, data_b64)
                return None

            elif message_type == 'TUNNEL_CLOSE':
                tid = (payload or {}).get('tunnel_id') or request_id
                if tid:
                    await self.tunnel_manager.close_tcp_tunnel(tid)
                return None
            
            elif message_type == 'PING':
                return {
                    'type': 'PONG',
                    'payload': {'timestamp': datetime.utcnow().isoformat()}
                }
            
            elif message_type == 'ACK':
                logger.debug("Received ACK from broker")
                if payload:
                    latest_ver = payload.get('latestAgentVersion')
                    bundle_url = payload.get('agentBundleUrl')
                    if latest_ver and bundle_url and updater.is_newer_version(latest_ver, AGENT_VERSION):
                        logger.warning(f"Mandatory update available on ACK: v{AGENT_VERSION} -> v{latest_ver}")
                        asyncio.create_task(self._run_ota_update(latest_ver, bundle_url))
                # Sync live running containers immediately upon connect/reconnect
                asyncio.create_task(self._send_heartbeat())
                return None

            elif message_type == 'UPDATE_AGENT':
                target_ver = payload.get('version') if payload else None
                bundle_url = payload.get('bundleUrl') if payload else None
                logger.warning(f"Received mandatory UPDATE_AGENT from broker: target v{target_ver}")
                if target_ver and bundle_url and updater.is_newer_version(target_ver, AGENT_VERSION):
                    asyncio.create_task(self._run_ota_update(target_ver, bundle_url))
                return {
                    'type': 'ACK',
                    'payload': {'message': f'Processing update to {target_ver}'}
                }
            
            elif message_type == 'STOP_AGENT':
                reason = payload.get('reason', 'Device deleted from broker by administrator') if payload else 'Device deleted from broker'
                logger.warning("====================================================")
                logger.warning(f"⚠️ Received STOP_AGENT from broker: {reason}")
                logger.warning("This machine has been removed from the CampusCompute platform.")
                logger.warning("Shutting down agent daemon...")
                logger.warning("====================================================")
                self.running = False
                if self.ws_client:
                    self.ws_client.running = False
                asyncio.create_task(self._shutdown_agent(reason=reason))
                return {
                    'type': 'ACK',
                    'payload': {'message': 'Agent shutting down'}
                }
            
            elif message_type == 'ERROR':
                # Handle ERROR messages from broker (don't send ERROR back)
                if payload:
                    error_msg = payload.get('message') or payload.get('error', 'Unknown error')
                else:
                    error_msg = 'Unknown error (no payload)'
                logger.error(f"Received ERROR from broker: {error_msg}")
                return None
            
            else:
                logger.warning(f"Unknown message type: {message_type}")
                return {
                    'type': 'ERROR',
                    'payload': {},
                    'error': f'Unknown message type: {message_type}'
                }
                
        except Exception as e:
            logger.error(f"Error handling message: {e}", exc_info=True)
            return {
                'type': 'ERROR',
                'payload': {},
                'error': str(e)
            }
    
    async def stop(self):
        """Stop the agent"""
        logger.info("Stopping agent...")
        self.running = False
        
        # Cancel tasks
        if self.heartbeat_task:
            self.heartbeat_task.cancel()
        if self.metrics_task:
            self.metrics_task.cancel()
        if self.container_check_task:
            self.container_check_task.cancel()
        if self.docker_watchdog_task:
            self.docker_watchdog_task.cancel()
        if self.update_check_task:
            self.update_check_task.cancel()
        
        # Close active tunnels and WebSocket
        await self.tunnel_manager.stop_all()
        if self.ws_client:
            await self.ws_client.disconnect()
        
        logger.info("Agent stopped")

    async def _on_device_removed(self, reason: str = "Device deleted from broker"):
        """Called when broker disconnects with device removal / deregistration notice"""
        logger.warning("====================================================")
        logger.warning(f"🛑 Device removed from CampusCompute: {reason}")
        logger.warning("Shutting down CampusCompute Agent daemon...")
        logger.warning("====================================================")
        await self._shutdown_agent(reason=reason)

    async def _shutdown_agent(self, reason: str = "Broker command"):
        """Clear CampusCompute resources, remove local agent registration, and stop cleanly"""
        import os
        import subprocess
        import sys
        from pathlib import Path

        try:
            logger.info("Clearing CampusCompute resources before stopping agent...")
            self.running = False
            if self.ws_client:
                self.ws_client.running = False

            # Cancel background tasks immediately
            for task in [self.heartbeat_task, self.metrics_task, self.container_check_task, self.docker_watchdog_task, self.update_check_task]:
                if task and not task.done():
                    task.cancel()
            
            # 1. Close all active terminal sessions & tunnels
            await self.tunnel_manager.stop_all()
            if hasattr(self, 'terminal_manager') and self.terminal_manager:
                try:
                    await self.terminal_manager.detach_all()
                except Exception as e:
                    logger.debug(f"Terminal detach warning during shutdown: {e}")

            # 2. Stop and delete all CampusCompute containers on this machine
            try:
                tracked_ids = list(self.containers.keys())
                removed_count = await asyncio.to_thread(
                    self.docker_manager.cleanup_campuscompute_containers,
                    tracked_ids
                )
                self.containers.clear()
                logger.info(f"Removed {removed_count} CampusCompute Docker container(s)")
            except Exception as e:
                logger.warning(f"Container cleanup error during shutdown: {e}")

            # 3. Disconnect WebSocket before deregistering local config/service
            if self.ws_client:
                try:
                    await self.ws_client.disconnect()
                except Exception:
                    pass

            # 4. If running as installed Windows service, remove local config, logon task, and service registration
            if os.environ.get("CAMPUSCOMPUTE_SERVICE") == "1":
                try:
                    cfg_path = Path(self.config.config_path)
                    if cfg_path.exists():
                        cfg_path.unlink()
                        logger.info(f"Deleted local agent config: {cfg_path}")
                except Exception as e:
                    logger.warning(f"Failed to delete local config.yaml: {e}")

                if sys.platform == "win32":
                    no_window = getattr(subprocess, "CREATE_NO_WINDOW", 0)
                    for cmd in (
                        ["schtasks", "/delete", "/tn", "CampusComputeStartDocker", "/f"],
                        ["sc", "delete", "CampusComputeAgent"],
                    ):
                        try:
                            subprocess.run(cmd, capture_output=True, timeout=10, creationflags=no_window)
                        except Exception:
                            pass
        except Exception as e:
            logger.error(f"Error during agent shutdown: {e}")
        finally:
            logger.warning(f"CampusCompute Agent cleared resources and stopped cleanly ({reason}). Exiting process.")
            os._exit(0)
    
    async def _heartbeat_loop(self):
        """Send heartbeat to broker periodically"""
        while self.running:
            try:
                await self._send_heartbeat()
                await asyncio.sleep(self.config.heartbeat_interval)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.error(f"Heartbeat error: {e}")
    
    async def _metrics_loop(self):
        """Send system metrics to broker periodically"""
        interval = self.config.get('monitoring.metrics_interval', 60)
        
        while self.running:
            try:
                await self._send_metrics()
                await asyncio.sleep(interval)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.error(f"Metrics error: {e}")
    
    async def _run_ota_update(self, target_version: str, bundle_url: str):
        """Download, validate, apply OTA update, and restart agent."""
        if self._update_lock.locked():
            return
        async with self._update_lock:
            try:
                if not updater.is_newer_version(target_version, AGENT_VERSION):
                    return
                updated = await asyncio.to_thread(updater.apply_update, bundle_url, target_version)
                if updated:
                    await asyncio.sleep(1)
                    if self.ws_client:
                        try:
                            await self.ws_client.disconnect()
                        except Exception:
                            pass
                    updater.restart_agent_process()
            except Exception as e:
                logger.error(f"OTA update to v{target_version} failed: {e}", exc_info=True)

    async def _update_check_loop(self):
        """Check for mandatory agent updates shortly after startup and every 15 minutes."""
        await asyncio.sleep(10)
        broker_url = self.config.get('broker.url', '')
        while self.running:
            try:
                update_info = await asyncio.to_thread(updater.check_for_update, broker_url)
                if update_info:
                    target_version, bundle_url = update_info
                    await self._run_ota_update(target_version, bundle_url)
                await asyncio.sleep(900)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.debug(f"Periodic update check error: {e}")
                await asyncio.sleep(900)

    async def _docker_watchdog_loop(self):
        """Ensure Docker daemon stays running while the agent is active"""
        while self.running:
            try:
                is_up = await asyncio.to_thread(self.docker_manager.is_docker_available)
                if not is_up:
                    logger.warning("Docker daemon is off — attempting to start Docker...")
                    is_up = await asyncio.to_thread(self.docker_manager.ensure_docker_running, 0)
                if is_up and self.docker_manager.client is not None:
                    self.terminal_manager.docker_client = self.docker_manager.client
                await asyncio.sleep(15)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.error(f"Docker watchdog error: {e}")
                await asyncio.sleep(15)

    async def _container_check_loop(self):
        """Check container status periodically"""
        interval = self.config.get('monitoring.container_check_interval', 10)
        
        while self.running:
            try:
                await self._check_containers()
                await asyncio.sleep(interval)
            except asyncio.CancelledError:
                break
            except Exception as e:
                logger.error(f"Container check error: {e}")
    
    async def _send_heartbeat(self):
        """Send heartbeat message to broker"""
        if not self.ws_client or not self.ws_client.is_connected():
            logger.debug("Skipping heartbeat - not connected")
            return
        
        metrics = self.system_monitor.get_all_metrics()
        running_cc = await asyncio.to_thread(self.docker_manager.get_running_campuscompute_containers)
        if running_cc is not None:
            for item in running_cc:
                cid = item['container_id']
                live_tunnels = self.tunnel_manager.get_container_tunnels(cid)
                if live_tunnels:
                    item['active_tunnels'] = live_tunnels
                if cid not in self.containers:
                    self.containers[cid] = {
                        'name': item['name'],
                        'image': item['image'],
                        'status': 'running',
                        'created_at': datetime.utcnow().isoformat(),
                    }
                else:
                    self.containers[cid]['status'] = 'running'

        payload = {
            'hostname': self.config.hostname,
            'lab_name': self.config.lab_name,
            'status': 'ONLINE',
            'cpu_percent': metrics['cpu']['current_load_percent'],
            'ram_percent': metrics['memory']['used_percent'],
            'total_cpu_cores': metrics['cpu']['total_cores'],
            'total_ram_bytes': metrics['memory']['total_bytes'],
            'total_disk_bytes': metrics['disk']['total_bytes'],
            'ram_used_bytes': metrics['memory']['used_bytes'],
            'disk_used_bytes': metrics['disk']['used_bytes'],
            'container_count': len(running_cc) if running_cc is not None else len(self.containers),
            'docker_version': self.docker_manager.get_docker_version(),
            'agent_version': AGENT_VERSION,
        }
        if running_cc is not None:
            payload['running_containers'] = running_cc
        local_ip = self.system_monitor.get_local_ip()
        if local_ip:
            payload['ip_address'] = local_ip
        
        # Add organization ID if present
        if self.config.organization_id:
            payload['organization_id'] = self.config.organization_id
        
        await self.ws_client.send_message('HEARTBEAT', payload)
        
        logger.debug(f"Heartbeat sent: CPU={metrics['cpu']['current_load_percent']:.1f}% "
                    f"RAM={metrics['memory']['used_percent']:.1f}%")
    
    async def _send_metrics(self):
        """Send detailed metrics to broker"""
        if not self.ws_client or not self.ws_client.is_connected():
            return
        
        metrics = self.system_monitor.get_all_metrics()
        await self.ws_client.send_message('METRICS_UPDATE', metrics)
        
        logger.info("Metrics sent to broker")
    
    async def _check_containers(self):
        """Check status of managed containers"""
        for container_id, info in list(self.containers.items()):
            try:
                status = self.docker_manager.get_container_status(container_id)
                
                if status != info.get('status'):
                    logger.info(f"Container {container_id[:12]} status changed: "
                              f"{info.get('status')} -> {status}")
                    info['status'] = status
                    
                    # Notify broker
                    await self._send_container_status(container_id, status)
                    
            except Exception as e:
                logger.error(f"Failed to check container {container_id}: {e}")
    
    async def _send_container_status(self, container_id: str, status: str):
        """Send container status update to broker"""
        if not self.ws_client or not self.ws_client.is_connected():
            return
        
        payload = {
            'container_id': container_id,
            'status': status,
        }
        
        await self.ws_client.send_message('CONTAINER_STATUS', payload)
        logger.debug(f"Container status update: {container_id[:12]} = {status}")
    
    async def handle_create_container(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle CREATE_CONTAINER command from broker"""
        try:
            # Extract container spec from payload
            container_name = data.get('containerName')
            image = data.get('image')
            cpu_cores = data.get('cpuCores')
            ram_bytes = data.get('ramBytes')
            disk_bytes = data.get('diskBytes')
            ports = data.get('ports') or []
            environment = data.get('environment') or {}
            command = data.get('command')
            
            logger.info(f"Creating container: {container_name} (image: {image})")
            logger.info(f"Resources: {cpu_cores} cores, {ram_bytes / (1024**3):.2f} GB RAM")
            
            # Check resource availability
            if not self.system_monitor.is_resource_available(cpu_cores, ram_bytes):
                logger.warning("Insufficient resources available")
                return {
                    'success': False,
                    'error': 'Insufficient resources available'
                }
            
            # Create container (runs in thread so WebSocket heartbeats keep running if Docker needs to boot)
            result = await asyncio.to_thread(
                self.docker_manager.create_container,
                container_name=container_name,
                image=image,
                cpu_cores=cpu_cores,
                ram_bytes=ram_bytes,
                disk_bytes=disk_bytes,
                environment=environment,
                ports=ports,
                command=command,
            )
            
            # Track container
            self.containers[result['container_id']] = {
                'name': container_name,
                'image': image,
                'status': result['status'],
                'created_at': datetime.utcnow().isoformat(),
            }
            
            logger.info(f"[SUCCESS] Container created successfully: {result['container_id'][:12]}")
            
            return {
                'success': True,
                'container_id': result['container_id'],
                'port_mappings': result.get('port_mappings', {}),
            }
            
        except Exception as e:
            logger.error(f"Failed to create container: {e}", exc_info=True)
            return {
                'success': False,
                'error': str(e)
            }
    
    async def handle_stop_container(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle STOP_CONTAINER command from broker"""
        try:
            container_id = data['container_id']
            
            logger.info(f"Stopping container: {container_id[:12]}")
            await self.tunnel_manager.stop_container_tunnels(container_id)
            success = await asyncio.to_thread(self.docker_manager.stop_container, container_id)
            
            if success and container_id in self.containers:
                self.containers[container_id]['status'] = 'stopped'
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to stop container: {e}")
            return {
                'success': False,
                'error': str(e)
            }
    
    async def handle_delete_container(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle DELETE_CONTAINER command from broker"""
        try:
            container_id = data['container_id']
            
            logger.info(f"Deleting container: {container_id[:12]}")
            await self.tunnel_manager.stop_container_tunnels(container_id)
            success = await asyncio.to_thread(self.docker_manager.delete_container, container_id, True)
            
            if success and container_id in self.containers:
                del self.containers[container_id]
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to delete container: {e}")
            return {
                'success': False,
                'error': str(e)
            }

    async def handle_restart_container(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle RESTART_CONTAINER command from broker"""
        try:
            container_id = data['container_id']
            
            logger.info(f"Restarting container: {container_id[:12]}")
            
            # Docker restart command
            result = await asyncio.to_thread(self.docker_manager.restart_container, container_id)
            port_mappings = {}
            if result:
                port_mappings = await asyncio.to_thread(self.docker_manager.get_container_ports, container_id)
            
            if result and container_id in self.containers:
                self.containers[container_id]['status'] = 'running'
            
            return {
                'success': result,
                'container_id': container_id,
                'port_mappings': port_mappings,
            }
            
        except Exception as e:
            logger.error(f"Failed to restart container: {e}")
            return {
                'success': False,
                'error': str(e)
            }

    async def handle_terminal_attach(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle TERMINAL_ATTACH command from broker"""
        try:
            container_id = data['container_id']
            terminal_session_id = data['terminal_session_id']
            cols = data.get('cols', 80)
            rows = data.get('rows', 24)
            
            logger.info(f"Attaching terminal session {terminal_session_id} to container {container_id[:12]}")
            
            # Ensure live Docker client is synced before attaching terminal
            if await asyncio.to_thread(self.docker_manager.ensure_docker_running, 30):
                self.terminal_manager.docker_client = self.docker_manager.client

            # Create callback for terminal output
            async def on_terminal_output(session_id: str, output: str):
                """Send terminal output to broker"""
                await self._send_terminal_output(session_id, output)
            
            success = await self.terminal_manager.attach_terminal(
                container_id,
                terminal_session_id,
                cols,
                rows,
                on_terminal_output
            )
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to attach terminal: {e}")
            return {
                'success': False,
                'error': str(e)
            }
    
    async def handle_terminal_detach(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle TERMINAL_DETACH command from broker"""
        try:
            terminal_session_id = data['terminal_session_id']
            
            logger.info(f"Detaching terminal session {terminal_session_id}")
            
            success = await self.terminal_manager.detach_terminal(terminal_session_id)
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to detach terminal: {e}")
            return {
                'success': False,
                'error': str(e)
            }
    
    async def handle_terminal_input(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle TERMINAL_INPUT command from broker"""
        try:
            terminal_session_id = data['terminal_session_id']
            input_data = data['input']
            
            success = await self.terminal_manager.send_input(terminal_session_id, input_data)
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to send terminal input: {e}")
            return {
                'success': False,
                'error': str(e)
            }
    
    async def handle_terminal_resize(self, data: Dict[str, Any]) -> Dict[str, Any]:
        """Handle TERMINAL_RESIZE command from broker"""
        try:
            terminal_session_id = data['terminal_session_id']
            cols = data.get('cols', 80)
            rows = data.get('rows', 24)
            
            logger.info(f"Resizing terminal {terminal_session_id} to {cols}x{rows}")
            
            success = await self.terminal_manager.resize_terminal(terminal_session_id, cols, rows)
            
            return {'success': success}
            
        except Exception as e:
            logger.error(f"Failed to resize terminal: {e}")
            return {
                'success': False,
                'error': str(e)
            }
    
    async def _send_terminal_output(self, terminal_session_id: str, output: str):
        """Send terminal output to broker"""
        try:
            if self.ws_client and self.ws_client.connected:
                payload = {
                    'terminal_session_id': terminal_session_id,
                    'output': output
                }
                
                await self.ws_client.send_message('TERMINAL_OUTPUT', payload)
        except Exception as e:
            logger.error(f"Failed to send terminal output: {e}")

    async def _handle_expose_port(self, request_id: Optional[str], payload: Dict[str, Any]):
        """Start cloudflared quick tunnel asynchronously and report URL to broker"""
        try:
            cid = payload.get('container_id')
            cport = int(payload.get('container_port'))
            hport = payload.get('host_port')
            url = await self.tunnel_manager.start_http_tunnel(cid, cport, int(hport) if hport else None)
            if self.ws_client and self.ws_client.connected:
                await self.ws_client.send_message('PORT_EXPOSED', {'url': url}, request_id=request_id)
        except Exception as e:
            logger.error(f"Failed to expose port for request {request_id}: {e}")
            if self.ws_client and self.ws_client.connected:
                await self.ws_client.send_message(
                    'PORT_EXPOSED', {'error': str(e)}, request_id=request_id, error=str(e)
                )

    async def _handle_tunnel_open(self, request_id: Optional[str], payload: Dict[str, Any]):
        """Open bidirectional TCP-over-WebSocket tunnel to container port"""
        tid = (payload or {}).get('tunnel_id') or request_id
        cid = (payload or {}).get('container_id')
        cport = int((payload or {}).get('container_port', 0))
        hport = (payload or {}).get('host_port')

        async def _on_data(tunnel_id: str, b64_data: str):
            if self.ws_client and self.ws_client.connected:
                await self.ws_client.send_message(
                    'TUNNEL_DATA', {'tunnel_id': tunnel_id, 'data': b64_data}, request_id=tunnel_id
                )

        async def _on_close(tunnel_id: str, reason: str):
            if self.ws_client and self.ws_client.connected:
                await self.ws_client.send_message(
                    'TUNNEL_CLOSE', {'tunnel_id': tunnel_id, 'reason': reason}, request_id=tunnel_id
                )

        if tid and cid and cport:
            await self.tunnel_manager.open_tcp_tunnel(
                tid, cid, cport, int(hport) if hport else None, _on_data, _on_close
            )
