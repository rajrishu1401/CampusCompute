/**
 * Generates a standalone zero-dependency Python 3 TCP-over-WebSocket bridge script
 * so students can connect raw TCP clients (psql, redis-cli, ssh, mysql, custom sockets)
 * to any published container port from anywhere via CampusCompute.
 */
export function buildTcpBridgeScript({ wsUrl, remotePort, localPort, containerName }) {
  const safeLocal = Number(localPort) || Number(remotePort) || 8000;
  return `#!/usr/bin/env python3
"""
CampusCompute TCP Bridge (Zero dependencies, Python 3.8+)
Forwards 127.0.0.1:${safeLocal} -> ${containerName || 'container'}:${remotePort}
Usage: python cc_tunnel_${remotePort}.py [local_port]
"""
import asyncio
import base64
import hashlib
import os
import ssl
import struct
import sys
import urllib.parse

WS_URL = ${JSON.stringify(wsUrl)}
DEFAULT_LOCAL_PORT = ${safeLocal}
GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


async def ws_connect(url: str):
    parsed = urllib.parse.urlparse(url)
    use_ssl = parsed.scheme == "wss"
    host = parsed.hostname
    port = parsed.port or (443 if use_ssl else 80)
    path = parsed.path + (f"?{parsed.query}" if parsed.query else "")
    ssl_ctx = ssl.create_default_context() if use_ssl else None
    reader, writer = await asyncio.open_connection(host, port, ssl=ssl_ctx)

    key = base64.b64encode(os.urandom(16)).decode("ascii")
    host_hdr = f"{host}:{port}" if parsed.port else host
    req = (
        f"GET {path} HTTP/1.1\\r\\n"
        f"Host: {host_hdr}\\r\\n"
        f"Upgrade: websocket\\r\\n"
        f"Connection: Upgrade\\r\\n"
        f"Sec-WebSocket-Key: {key}\\r\\n"
        f"Sec-WebSocket-Version: 13\\r\\n\\r\\n"
    )
    writer.write(req.encode("ascii"))
    await writer.drain()

    status = await reader.readline()
    if b"101" not in status:
        raise RuntimeError(f"WebSocket handshake failed: {status.decode(errors='replace').strip()}")
    expected = base64.b64encode(hashlib.sha1((key + GUID).encode("ascii")).digest()).decode("ascii")
    accepted = False
    while True:
        line = await reader.readline()
        if not line or line == b"\\r\\n":
            break
        if line.lower().startswith(b"sec-websocket-accept:"):
            val = line.split(b":", 1)[1].strip().decode("ascii")
            accepted = (val == expected)
    if not accepted:
        raise RuntimeError("Invalid Sec-WebSocket-Accept header")
    return reader, writer


def encode_frame(opcode: int, payload: bytes) -> bytes:
    mask = os.urandom(4)
    length = len(payload)
    header = bytearray([0x80 | opcode])
    if length < 126:
        header.append(0x80 | length)
    elif length < 65536:
        header.append(0x80 | 126)
        header.extend(struct.pack("!H", length))
    else:
        header.append(0x80 | 127)
        header.extend(struct.pack("!Q", length))
    header.extend(mask)
    masked = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
    return bytes(header) + masked


async def read_frame(reader: asyncio.StreamReader):
    head = await reader.readexactly(2)
    opcode = head[0] & 0x0F
    masked = (head[1] & 0x80) != 0
    length = head[1] & 0x7F
    if length == 126:
        length = struct.unpack("!H", await reader.readexactly(2))[0]
    elif length == 127:
        length = struct.unpack("!Q", await reader.readexactly(8))[0]
    mask = await reader.readexactly(4) if masked else None
    payload = await reader.readexactly(length)
    if mask:
        payload = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
    return opcode, payload


async def handle_client(tcp_reader: asyncio.StreamReader, tcp_writer: asyncio.StreamWriter):
    ws_reader = ws_writer = None
    try:
        ws_reader, ws_writer = await ws_connect(WS_URL)

        async def tcp_to_ws():
            while True:
                data = await tcp_reader.read(16384)
                if not data:
                    break
                ws_writer.write(encode_frame(0x2, data))
                await ws_writer.drain()

        async def ws_to_tcp():
            while True:
                opcode, payload = await read_frame(ws_reader)
                if opcode in (0x1, 0x2):
                    tcp_writer.write(payload)
                    await tcp_writer.drain()
                elif opcode == 0x9:
                    ws_writer.write(encode_frame(0xA, payload))
                    await ws_writer.drain()
                elif opcode == 0x8:
                    break

        t1 = asyncio.create_task(tcp_to_ws())
        t2 = asyncio.create_task(ws_to_tcp())
        done, pending = await asyncio.wait({t1, t2}, return_when=asyncio.FIRST_COMPLETED)
        for p in pending:
            p.cancel()
    except Exception as exc:
        print(f"[Tunnel] Connection closed: {exc}", file=sys.stderr)
    finally:
        for w in (tcp_writer, ws_writer):
            if w:
                try:
                    w.close()
                except Exception:
                    pass


async def main():
    local_port = int(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_LOCAL_PORT
    server = await asyncio.start_server(handle_client, "127.0.0.1", local_port)
    print(f"CampusCompute TCP Bridge listening on 127.0.0.1:{local_port} -> port ${remotePort}")
    print("Press Ctrl+C to stop.")
    async with server:
        await server.serve_forever()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\\nStopped.")
`;
}
