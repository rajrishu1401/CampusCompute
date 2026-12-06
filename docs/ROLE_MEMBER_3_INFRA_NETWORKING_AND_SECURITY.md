# Member 3 (Cloud C) — Infrastructure, Networking & Security Study & Viva Guide

**Primary Role:** Infrastructure, Networking & Monitoring  
**Main Ownership:** Cloud-Hybrid Hosting, Persistent WebSocket IPC, Zero-Config Tunneling (`cloudflared` & TCP Bridge), Terminal Streaming, Monitoring Telemetry & Multi-Layer Security

---

## 1. Your 30-Second Viva Pitch

> "I architected the cloud hosting, cross-NAT networking, tunneling, monitoring, and security infrastructure of CampusCompute. Our control plane runs on Vercel, Render, and Neon PostgreSQL while edge agents run behind campus firewalls—connecting outbound over encrypted WebSockets with zero open campus ports. I also implemented public HTTPS service URLs via Cloudflare Quick Tunnels, a custom TCP-over-WebSocket bridge for database protocols like PostgreSQL, authenticated `xterm.js` terminal streams, 30s/90s health monitoring, login rate limiting, and JWT RBAC enforcement."

---

## 2. Core Engineering Concepts You Must Master

### A. Cloud-Hybrid Hosting & Economic Model
- **Frontend (Vercel Global CDN):** Serves static React/Vite assets globally over TLS 1.3 with zero server management.
- **Control Plane (Render Cloud):** Hosts Spring Boot 3.2 (Java 17) supporting long-lived HTTPS REST and WebSocket (`wss://`) upgrades cleanly.
- **Database (Neon Serverless PostgreSQL 15+):** Managed encrypted relational database with HikariCP connection pooling and automated startup enum constraint checks.
- **Distribution & Tunnels (GitHub Releases + Cloudflare Edge):** Hosts the standalone `.exe` installer/OTA bundles and provides ephemeral edge HTTPS endpoints (`*.trycloudflare.com`).
- **Financial Viability:** For 300 lab workstations (~660 virtual cores & 2.6 TB idle RAM at 55% availability), annual cloud control-plane hosting (~INR 1.5–3.3 lakhs/yr) replaces ~INR 62.5 lakhs/yr in public cloud expenses—saving **over INR 59.2 lakhs annually (94–97%)**.

### B. Outbound NAT Traversal & WebSocket Multiplexing
University campuses place lab PCs behind strict NAT and firewalls. Opening SSH/HTTP ports on hundreds of lab desktops is insecure and impossible without campus IT changes.
- **Persistent `/ws/agent` Control Link:** Every lab agent initiates an outbound TLS WebSocket (`443`) to Render. Once connected, commands (`CREATE`, `STOP`, `EXPOSE_PORT`, `UPDATE_AGENT`), terminal bytes, and raw TCP tunnel frames multiplex bidirectionally through that single persistent connection.

### C. How Container Service URLs Are Created & Function (`TunnelManager` & `TunnelWebSocketHandler`)
CampusCompute handles **two distinct classes of network traffic**:

1. **HTTP / Web Services — Cloudflare Quick Tunnels (`*.trycloudflare.com`):**
   - When a student clicks **Expose Port**, Render dispatches `EXPOSE_PORT` to the agent.
   - The agent ensures the verified `cloudflared` binary is cached locally, resolves `127.0.0.1:<dynamicHostPort>`, and spawns `cloudflared` to open an outbound encrypted tunnel to Cloudflare Edge.
   - `cloudflared` returns a unique `https://<random-subdomain>.trycloudflare.com` URL, which the agent sends back via `PORT_EXPOSED` and Render saves to the container record.
   - External visitors hit Cloudflare Edge over HTTPS -> traverse the outbound tunnel -> land on Docker's loopback port cleanly. Stopping or deleting the container kills `cloudflared` immediately.

2. **Raw TCP / Database Services (PostgreSQL `5432`, MySQL, SSH) — TCP-over-WebSocket Bridge:**
   - Free HTTP Quick Tunnels cannot forward non-HTTP binary TCP streams.
   - Students download a zero-dependency Python 3 client script (`cc_tunnel_<port>.py`) pre-configured with their JWT and Render's **`/ws/tunnel/{containerId}/{port}`** endpoint.
   - Local clients (DBeaver, `psql`) connect to `127.0.0.1:<localPort>`. The script wraps TCP socket payloads into base64 control/data frames (`TUNNEL_OPEN`, `TUNNEL_DATA`, `TUNNEL_CLOSE`), streaming them through Render's WebSocket broker -> Agent's `/ws/agent` link -> target container's loopback port in real time.

### D. Interactive Browser Terminal (`xterm.js` over `/ws/terminal`)
- Connects browser `xterm.js` via `/ws/terminal/{containerId}?token=<jwt>`, validates user RBAC, attaches a container PTY shell through the agent, streams stdin/stdout bidirectionally under 50 ms on LANs, and sends **30-second keepalive pings** so cloud reverse proxies never drop idle sessions.

### E. Health Monitoring & Reliability
- **30-Second Telemetry:** Tracks live CPU load %, RAM, disk, and OS/Docker/Agent versions per node.
- **90-Second Offline Failover:** Any node silent for >90s flips automatically to `OFFLINE` so students never get scheduled onto unplugged machines.

### F. Multi-Layer Security Defense-in-Depth
1. **Sliding-Window Login Rate Limiting:** Maximum **5 attempts per minute per IP** (`/api/auth/login`), returning HTTP `429 Too Many Requests` against credential stuffing.
2. **Stateless JWT + 4-Role RBAC:** HMAC-SHA256 tokens carry user/org/role claims (`ROOT`, `ORG_ADMIN`, `FACULTY`, `STUDENT`), paired with BCrypt hashing (10 rounds) and forced first-login password change.
3. **Node Auth Hardening:** 10-minute single-use enrollment tokens burn immediately upon use in exchange for a long-lived `deviceSecret`.
4. **HTTP Security Headers:** Server enforces `Content-Security-Policy (CSP)`, `X-Frame-Options: SAMEORIGIN`, and `X-Content-Type-Options: nosniff` alongside allowlisted CORS.
5. **Lab-Scoped Faculty Isolation:** Faculty container endpoints verify `container -> device -> lab -> faculty` ownership before allowing Stop/Delete actions.

---

## 3. Member 3 Viva Questions & Model Answers

1. **Q: How can a student sitting at home connect to a container inside a university lab without a VPN or router port forwarding?**  
   **A:** Every lab node dials **out** over port 443 (`wss://.../ws/agent`) to Render, and web services dial **out** via `cloudflared` to Cloudflare Edge. Since both links are outbound TLS, campus NAT/firewalls permit them automatically without inbound exceptions.

2. **Q: Why couldn't you just use Cloudflare Quick Tunnels for PostgreSQL (`5432`) as well?**  
   **A:** Unauthenticated TryCloudflare quick tunnels only proxy HTTP/HTTPS and WebSocket traffic; raw binary TCP protocols like PostgreSQL wire protocol fail at the HTTP edge. Our `/ws/tunnel` WebSocket bridge solves this cleanly without requiring student Cloudflare accounts.

3. **Q: Doesn't the `*.trycloudflare.com` URL let anyone on the internet access a student's container?**  
   **A:** Exposure is explicit opt-in per container port by the student, terminates cleanly as soon as the container stops/expires, and exposes *only* that specific sandboxed container port—never the host OS, campus LAN, or database admin interfaces.

4. **Q: Why send 30-second pings on the browser WebSocket terminal?**  
   **A:** Managed cloud proxies (like Render/Cloudflare) close idle WebSocket TCP connections typically after 60–100 seconds of silence. Sending lightweight 30-second WebSocket keepalive pings keeps long debugging or compilation terminal sessions alive smoothly.

5. **Q: What stops an attacker from brute-forcing faculty or admin logins?**  
   **A:** Our sliding-window rate limiter restricts `/api/auth/login` to **5 requests per minute per IP**, returning HTTP `429`, while accounts generated via bulk CSV enforce temporary password rotation (`mustChangePassword`) upon first sign-in.

6. **Q: Why didn't you deploy ELK/Prometheus/Redis servers right now?**  
   **A:** Running separate Redis/ELK/Prometheus nodes adds significant fixed cloud hosting cost and operational complexity. Maintaining WebSocket registries and rate-limit buckets in JVM memory while using Neon PostgreSQL kept operating costs minimal (~94–97% savings vs AWS) while meeting all telemetry and scale goals.

7. **Q: If the Render backend restarts, what happens to connected lab agents?**  
   **A:** Agents detect the closed WebSocket, run automatic exponential-backoff reconnection, re-authenticate using their stored `deviceSecret`, and immediately push a fresh heartbeat + `docker ps` snapshot to resynchronize cluster state cleanly.

8. **Q: Which automated tests verify your security and access controls?**  
   **A:** `AuthRateLimiterAndAccessTest` (3 JUnit tests confirming sliding 5/min HTTP 429 enforcement and role isolation) plus `LabAndFacultyManagementTest` RBAC checks and `test_agent_core.py` tunnel/secret tests.
