"""
WebSocket client for connecting agent to broker
"""

import asyncio
import json
import logging
from datetime import datetime
from typing import Optional, Callable, Dict, Any
import websockets
from websockets.exceptions import ConnectionClosed, WebSocketException

logger = logging.getLogger(__name__)


class BrokerWebSocketClient:
    """WebSocket client for broker communication"""
    
    def __init__(self, broker_url: str, device_id, message_handler: Callable, 
                 enrollment_token: Optional[str] = None, organization_id: Optional[int] = None,
                 on_deregistered: Optional[Callable] = None,
                 device_secret: Optional[str] = None,
                 on_credentials_issued: Optional[Callable] = None):
        """
        Initialize WebSocket client
        
        Args:
            broker_url: WebSocket URL (e.g., ws://localhost:8081/ws/agent)
            device_id: Device ID for this agent (can be string or int)
            message_handler: Async function to handle incoming messages
            enrollment_token: Optional one-time enrollment token for first-time registration
            organization_id: Optional organization ID
            on_deregistered: Optional callback called when broker permanently removes/rejects device
            device_secret: Permanent per-device secret issued after one-time enrollment
            on_credentials_issued: Optional callback(device_secret) invoked when broker issues a secret
        """
        self.broker_url = broker_url
        self.device_id = device_id  # Can be string initially, will become int after enrollment
        self.message_handler = message_handler
        self.enrollment_token = enrollment_token
        self.organization_id = organization_id
        self.on_deregistered = on_deregistered
        self.device_secret = device_secret
        self.on_credentials_issued = on_credentials_issued
        self.websocket: Optional[websockets.WebSocketClientProtocol] = None
        self.connected = False
        self.enrolled = False  # Track if device is enrolled
        self.reconnect_interval = 5  # seconds
        self.running = False
    
    @staticmethod
    def is_deregistration(code: Optional[int], reason: Optional[str]) -> bool:
        """Check if close code or reason indicates device was deleted, not found, or unauthorized"""
        if not reason and not code:
            return False
        
        reason_lower = (reason or "").lower()
        fatal_keywords = [
            "device removed",
            "device not found",
            "not registered",
            "invalid enrollment token",
            "enrollment token has",
            "invalid or revoked device credentials",
            "organization mismatch",
            "device deleted",
            "deregistered"
        ]
        
        if any(keyword in reason_lower for keyword in fatal_keywords):
            return True
            
        if code == 1008 and any(k in reason_lower for k in ["device", "token", "org", "unauthorized", "removed"]):
            return True
            
        return False

    async def _trigger_deregistered(self, reason: str):
        """Handle fatal deregistration event from broker"""
        self.running = False
        self.connected = False
        if self.on_deregistered:
            try:
                if asyncio.iscoroutinefunction(self.on_deregistered):
                    await self.on_deregistered(reason)
                else:
                    self.on_deregistered(reason)
            except Exception as e:
                logger.error(f"Error in on_deregistered callback: {e}")
    
    async def connect(self):
        """Connect to broker WebSocket"""
        self.running = True
        
        while self.running:
            try:
                # Build URL with deviceId query param & advertise permanent secret support
                url = f"{self.broker_url}?deviceId={self.device_id}&supportsSecret=1"
                
                # Authenticate with permanent device_secret if issued, else one-time enrollment token
                if self.device_secret:
                    url += f"&deviceSecret={self.device_secret}"
                elif self.enrollment_token and not self.enrolled:
                    url += f"&enrollmentToken={self.enrollment_token}"
                    logger.info(f"Connecting with one-time enrollment token: {self.enrollment_token[:8]}...")
                
                # Add organization ID if present
                if self.organization_id:
                    url += f"&organizationId={self.organization_id}"
                
                logger.info(f"Connecting to broker: {self.broker_url}")
                
                async with websockets.connect(
                    url,
                    ping_interval=30,
                    ping_timeout=10,
                    close_timeout=10,
                ) as websocket:
                    self.websocket = websocket
                    self.connected = True
                    
                    logger.info("[SUCCESS] Connected to broker successfully")
                    
                    # If we had an enrollment token, mark as enrolled after successful connection
                    if self.enrollment_token and not self.enrolled:
                        self.enrolled = True
                        logger.info("[SUCCESS] Device enrolled successfully")
                    
                    # Start receiving messages
                    await self._receive_loop()
                    
            except ConnectionClosed as e:
                logger.warning(f"Connection closed: code={e.code}, reason={e.reason}")
                self.connected = False
                self.websocket = None
                
                if self.is_deregistration(e.code, e.reason) or self.is_deregistration(None, str(e)):
                    logger.warning(f"🛑 Device removed or not found on broker ({e.reason or e}). Terminating reconnection.")
                    await self._trigger_deregistered(e.reason or str(e))
                    break
                
            except WebSocketException as e:
                logger.error(f"WebSocket error: {e}")
                self.connected = False
                self.websocket = None
                
            except Exception as e:
                logger.error(f"Connection error: {e}")
                self.connected = False
                self.websocket = None
            
            # Reconnect after delay
            if self.running:
                logger.info(f"Reconnecting in {self.reconnect_interval} seconds...")
                await asyncio.sleep(self.reconnect_interval)
    
    async def disconnect(self):
        """Disconnect from broker"""
        logger.info("Disconnecting from broker...")
        self.running = False
        self.connected = False
        
        if self.websocket:
            await self.websocket.close()
            self.websocket = None
    
    async def send_message(self, message_type: str, payload: Optional[Dict[str, Any]] = None, 
                          request_id: Optional[str] = None, error: Optional[str] = None):
        """
        Send message to broker
        
        Args:
            message_type: Type of message (HEARTBEAT, CONTAINER_CREATED, etc.)
            payload: Message payload (optional)
            request_id: Request ID for request-response tracking (optional)
            error: Error message (optional)
        """
        if not self.connected or not self.websocket:
            logger.warning(f"Cannot send {message_type}: not connected")
            return False
        
        try:
            message = {
                'type': message_type,
                'deviceId': self.device_id,
                'timestamp': None,  # Let backend set timestamp
                'payload': payload or {},
            }
            
            # Add organization ID if present
            if self.organization_id:
                message['organizationId'] = self.organization_id
            
            if request_id:
                message['requestId'] = request_id
            
            if error:
                message['error'] = error
            
            # Send JSON message
            await self.websocket.send(json.dumps(message))
            logger.debug(f"Sent {message_type} message to broker")
            return True
            
        except ConnectionClosed as e:
            logger.warning(f"Failed to send {message_type}: connection closed (code={e.code}, reason={e.reason})")
            self.connected = False
            self.websocket = None
            if self.is_deregistration(e.code, e.reason) or self.is_deregistration(None, str(e)):
                logger.warning(f"🛑 Device removed or deregistered during send ({e.reason or e}). Terminating client.")
                await self._trigger_deregistered(e.reason or str(e))
            return False
        except Exception as e:
            err_str = str(e)
            logger.error(f"Failed to send message: {e}")
            if self.is_deregistration(None, err_str):
                logger.warning(f"🛑 Device removed or deregistered during send: {err_str}")
                await self._trigger_deregistered(err_str)
            return False
    
    async def _receive_loop(self):
        """Receive messages from broker"""
        try:
            async for message in self.websocket:
                try:
                    # Parse JSON message
                    data = json.loads(message)
                    
                    # Handle message
                    await self._handle_message(data)
                    
                except json.JSONDecodeError as e:
                    logger.error(f"Invalid JSON message: {e}")
                    
                except Exception as e:
                    logger.error(f"Error handling message: {e}")
                    
        except ConnectionClosed as e:
            logger.info(f"Connection closed by broker: code={e.code}, reason={e.reason}")
            self.connected = False
            if self.is_deregistration(e.code, e.reason) or self.is_deregistration(None, str(e)):
                logger.warning(f"🛑 Device removed or deregistered in receive loop ({e.reason or e}). Stopping agent.")
                await self._trigger_deregistered(e.reason or str(e))
            
        except Exception as e:
            logger.error(f"Receive loop error: {e}")
            self.connected = False
    
    async def _handle_message(self, data: Dict[str, Any]):
        """
        Handle incoming message from broker
        
        Args:
            data: Parsed JSON message
        """
        message_type = data.get('type')
        request_id = data.get('requestId')
        payload = data.get('payload', {})
        
        logger.info(f"Received {message_type} message from broker")
        logger.debug(f"Message data: {data}")
        
        # Handle ACK message - may contain device ID and permanent deviceSecret after enrollment
        if message_type == 'ACK' and payload:
            if 'deviceId' in payload:
                numeric_device_id = payload.get('deviceId')
                if numeric_device_id and isinstance(numeric_device_id, int):
                    logger.info(f"Received numeric device ID from broker: {numeric_device_id}")
                    self.device_id = numeric_device_id
            issued_secret = payload.get('deviceSecret')
            if issued_secret:
                self.device_secret = issued_secret
                self.enrollment_token = None
                self.enrolled = True
                logger.info("[SUCCESS] Exchanged enrollment token for permanent device_secret")
                if self.on_credentials_issued:
                    try:
                        self.on_credentials_issued(issued_secret)
                    except Exception as ce:
                        logger.error(f"Error saving device_secret: {ce}")
        
        # Route to message handler
        try:
            result = await self.message_handler(message_type, payload, request_id)
            
            # Send response if handler returns result
            if result and isinstance(result, dict):
                response_type = result.get('type')
                response_payload = result.get('payload')
                response_error = result.get('error')
                
                if response_type:
                    await self.send_message(
                        response_type,
                        response_payload,
                        request_id,
                        response_error
                    )
                    
        except Exception as e:
            logger.error(f"Message handler error: {e}")
            
            # Send error response
            await self.send_message(
                'ERROR',
                None,
                request_id,
                str(e)
            )
    
    def is_connected(self) -> bool:
        """Check if connected to broker"""
        return self.connected and self.websocket is not None


if __name__ == "__main__":
    # Test WebSocket client
    logging.basicConfig(
        level=logging.DEBUG,
        format='%(asctime)s - %(name)s - %(levelname)s - %(message)s'
    )
    
    async def test_handler(msg_type, payload, request_id):
        logger.info(f"Test handler: {msg_type} - {payload}")
        return None
    
    async def main():
        client = BrokerWebSocketClient(
            "ws://localhost:8081/ws/agent",
            1,
            test_handler
        )
        
        try:
            await client.connect()
        except KeyboardInterrupt:
            await client.disconnect()
    
    asyncio.run(main())
