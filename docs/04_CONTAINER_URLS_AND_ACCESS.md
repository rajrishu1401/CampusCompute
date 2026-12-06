# 04 — Container Service URLs, Port Exposure & Browser Terminal Access

One of the hardest networking problems in a private academic cloud is **reachability**: how can a student sitting at home or in a hostel connect to a web server, Python app, PostgreSQL database, or bash shell running inside a Docker container on a lab PC hidden behind university NAT routers and campus firewalls?

CampusCompute solves this with three clean, complementary access mechanisms—requiring **zero router port-forwarding**, **zero VPN setup**, and **zero campus public IP addresses**.

---

## Step 1: How Container Ports Are Published Safely on the Lab PC

Whenever a student launches a container and specifies **Exposed Ports** (for example `80` for Nginx, `3000` for Node.js, `8000` for Python HTTP, or `5432` for PostgreSQL):

1. **Isolated Host Port Binding:** The Python agent instructs Docker not to bind fixed host ports directly (which would cause port collisions if two students run web servers on the same lab PC), nor open them on the lab PC's campus LAN IP. Instead, Docker publishes each requested internal container port dynamically onto a random ephemeral high port bound **exclusively to the loopback interface** (`127.0.0.1:<dynamicHostPort>`).
2. **Dynamic Mapping Persisted:** As soon as Docker creates the container, the agent inspects the container's runtime network table, captures the mapping (e.g., internal container port `80` -> host loopback `127.0.0.1:49215`), and returns that mapping to the backend inside `CONTAINER_STATUS` (`RUNNING`).
3. **Why Loopback Only Is Critical:** Binding only to `127.0.0.1` guarantees that neighboring machines or unauthorized scanners on the university Wi-Fi/LAN can never directly connect to a student's raw database or test server port.

---

## Step 2: How Public Web Service URLs Are Created & Function (Cloudflare Quick Tunnels)

For **HTTP / WebSocket workloads** (Node.js APIs, Nginx websites, Jupyter notebooks, Python HTTP servers, React dev apps), students want an instant shareable browser URL.

### How the URL Is Created
1. **Student Requests Public Access:** Inside the Student Containers page, the student clicks the globe **Public Access** icon on a running container and chooses **Expose Port (HTTPS Quick Tunnel)** for one of the container's exposed ports (e.g., port `80`).
2. **Backend Dispatches `EXPOSE_PORT`:** The Spring Boot backend verifies ownership and sends an `EXPOSE_PORT` message down the target lab machine's persistent `/ws/agent` WebSocket containing the `containerId` and requested `containerPort`.
3. **Agent Resolves Loopback Target:** The agent's **Tunnel Manager** looks up the exact local target (`127.0.0.1:<dynamicHostPort>`) for that container.
4. **Automatic `cloudflared` Provisioning:** If the `cloudflared` binary is not yet present on the lab machine, the agent automatically downloads the official verified Cloudflare binary into its local `bin/` folder once.
5. **Spawning the Quick Tunnel:** The agent launches a managed `cloudflared` child process instructing it to open a quick tunnel pointing specifically to `http://127.0.0.1:<dynamicHostPort>`.
6. **Capturing & Persisting the Public URL:** `cloudflared` establishes an outbound encrypted tunnel to Cloudflare's global edge network and prints its dynamically generated ephemeral HTTPS domain matching the pattern `https://<random-words>.trycloudflare.com`. The agent captures this URL from stdout, notifies the backend via `PORT_EXPOSED`, and the backend persists the mapping onto the container's `serviceUrlsJson` record so it remains clickable in the Student UI.

### How the URL Functions End-to-End When Someone Visits It
When the student (or a project evaluator anywhere on the internet) clicks `https://<random-words>.trycloudflare.com`:
1. **DNS & TLS Termination:** Browser traffic hits Cloudflare's nearest Edge POP over HTTPS (TLS 1.3 with valid SSL certificate).
2. **Edge-to-Lab Tunnel Traversal:** Cloudflare forwards the HTTP request across the already-open outbound encrypted connection maintained by the `cloudflared` daemon inside the campus lab.
3. **Loopback Delivery to Container:** `cloudflared` sends the plain local request to `127.0.0.1:<dynamicHostPort>`, which Docker NAT forwards seamlessly into port `80` (or `3000`, `8000`, etc.) inside the isolated student container.
4. **Automatic Cleanup:** If the student stops or deletes the container—or when the container's requested duration expires—the agent terminates the associated `cloudflared` child process cleanly, immediately closing the public endpoint.

---

## Step 3: How Raw TCP / Database Connections Work (TCP-over-WebSocket Bridge)

Free unauthenticated Cloudflare Quick Tunnels work at the HTTP/WebSocket layer, which means raw binary TCP protocols—like **PostgreSQL (`5432`)**, **MySQL (`3306`)**, **Redis (`6379`)**, or **SSH (`22`)**—cannot pass through an HTTP reverse proxy directly.

CampusCompute solves this transparently via a **Raw TCP-over-WebSocket Multiplexed Bridge**:

### How It Works
1. **Local Bridge Script Generation:** On the Public Access modal, alongside the HTTPS tunnel button, the Student Portal offers a one-click download for a pre-configured, **zero-dependency Python 3 client script** (`cc_tunnel_<port>.py`) tailored with the student's JWT token, container ID, target container port, and the Render `/ws/tunnel/{containerId}/{port}` WebSocket endpoint.
2. **Student Runs Local Bridge:** The student runs the script on their personal laptop. It opens a lightweight local TCP listener (for example `127.0.0.1:5432` or a chosen local port) and establishes an authenticated outbound WebSocket connection to Render.
3. **Bidirectional Byte Multiplexing:**
   - When the student opens **DBeaver**, **pgAdmin**, **psql**, or a local backend app and connects to `127.0.0.1:<localPort>`, the script accepts the TCP socket and assigns it a unique `connectionId`.
   - The script encodes outgoing raw TCP bytes into base64 **tunnel frames** (`TUNNEL_OPEN`, `TUNNEL_DATA`, `TUNNEL_CLOSE`) and streams them over WebSocket to the Spring Boot **TunnelWebSocketHandler** on Render.
   - Render relays those frames down the target lab node's existing `/ws/agent` connection.
   - The agent's **Tunnel Manager** opens a matching local TCP socket to `127.0.0.1:<dynamicHostPort>` on the lab machine, piping bytes bidirectionally between the database container and the student's laptop in real time.

---

## Step 4: How the In-Browser Interactive Terminal Works (`xterm.js`)

For interactive Linux shell access without needing SSH keys or client tools, CampusCompute embeds a browser terminal powered by **`xterm.js`**:

1. **Authenticated Handshake:** Clicking the terminal button opens `/student/terminal/:containerId` and connects via WSS to `/ws/terminal/{containerId}?token=<jwt>`.
2. **RBAC Verification:** The backend validates the JWT signature and verifies the requesting student owns the container (or holds org admin privileges) and that the container is currently `RUNNING`.
3. **PTY Attachment:** The control plane notifies the campus agent to attach a pseudo-terminal (`PTY`) session (`/bin/bash` or `/bin/sh`) inside the running Docker container.
4. **Live Keystrokes & Keepalive:** Keystrokes and window resize events stream instantaneously over WebSocket from `xterm.js` -> Render -> Agent -> Docker PTY, while stdout/stderr streams straight back to the browser canvas. A built-in 30-second WebSocket heartbeat ping prevents cloud load balancers on Render from dropping idle interactive shell sessions.
