# 02 — Hosting & Production Deployment Architecture

## Cloud-Hybrid Topology Overview

CampusCompute uses a **Cloud-Hybrid Deployment Model**:
- The **User Interface**, **Orchestration Control Plane**, **Database**, and **Software Distribution** are hosted on modern managed cloud platforms so students and faculty can reach the portal from anywhere—hostels, homes, or campus classrooms—with near-zero server maintenance.
- The **Actual Compute Execution** happens locally on university laboratory computers behind campus firewalls.

This eliminates the need for expensive institutional server racks to run the dashboard, while keeping heavy container CPU/RAM workloads on existing campus desktop hardware.

---

## Where Each Component Is Hosted

### 1. Frontend Web Application — Vercel Global Edge CDN
- **Deployment Target:** Hosted as a static single-page bundle on **Vercel**.
- **How It Works:** When code changes are merged to the main repository branch, Vercel automatically builds the React/Vite bundle and distributes HTML, CSS, and JavaScript chunks globally across edge nodes over **HTTPS / TLS 1.3**.
- **Environment Configuration:** Production builds bind cleanly to the live Render backend HTTPS and WSS origins so browsers communicate seamlessly with the API and WebSocket gateways.

### 2. Backend Control Plane — Render Cloud
- **Deployment Target:** Hosted as a containerized Java 17 Spring Boot web service on **Render**.
- **Why Render Works Well Here:** Render terminates TLS automatically and natively supports long-lived **WebSocket (`wss://`) upgrades** for `/ws/agent`, `/ws/terminal`, and `/ws/tunnel` alongside regular REST HTTPS requests.
- **Startup Database Resilience:** Because rolling cloud upgrades can introduce new roles (such as `FACULTY`) or lifecycle states onto an existing PostgreSQL database, a built-in startup initializer inspects PostgreSQL constraint metadata on boot and synchronizes enum `CHECK` rules automatically before accepting traffic.
- **Cloud Timezone Normalization:** Cloud servers typically run in **UTC**. Rather than relying on the JVM host timezone, CampusCompute persists explicit **IANA timezone identifiers** (for example `Asia/Kolkata`) on academic lab reservations so timetable locks behave identically whether triggered in India or evaluated on a US/EU Render node.

### 3. Relational Database — Neon Serverless PostgreSQL
- **Deployment Target:** Hosted on **Neon Cloud (PostgreSQL 15+)** using encrypted SSL connections.
- **Managed Persistence:** Holds organizations, role accounts, lab metadata, enrolled devices, container definitions, active runtime state, enrollment tokens, and recurring/one-time timetable bookings.
- **High-Integrity Relations:** Uses `Long` (`BIGINT`) primary keys, foreign-key references (`faculty_id`, `lab_id`, `device_id`, `organization_id`), cryptographic per-node `deviceSecret` credentials, and automated connection pooling via HikariCP so concurrent heartbeats from dozens of lab nodes never exhaust database connections.

### 4. Installer Distribution & Agent Self-Updates — GitHub Releases
- **Deployment Target:** **GitHub Releases** acts as the canonical distribution hub for both initial machine onboarding and silent agent upgrades.
- **What Is Hosted There:**
  - The standalone Windows graphical installer executable (`campuscompute_installer.exe`).
  - Versioned Python agent packages and version manifest metadata.
- **How Admin Distribution Works:** Organization Admins click a single download button in the Admin Devices portal to obtain the installer pre-linked to the platform's public release stream.
- **How OTA Updates Work:** When the control plane detects a newer released agent version (or an admin pushes an update), the running agent downloads the signed release bundle directly over HTTPS, swaps its runtime payload safely, and restarts its service automatically.

### 5. Public Service Exposure — Cloudflare Edge Network
- **Deployment Target:** **Cloudflare TryCloudflare Edge** (`*.trycloudflare.com`).
- **How It Works:** Whenever a student exposes a container's web port, the campus lab agent spawns a local `cloudflared` tunnel client that opens an outbound encrypted connection to Cloudflare's nearest edge server. Cloudflare provisions an instant HTTPS subdomain pointing straight to that specific container without opening any campus router port.

### 6. Campus Laboratory Nodes — University Desktops & Laptops
- **Deployment Target:** Physical Windows 10/11 workstations (primary campus target) and Linux lab PCs inside university rooms such as *SOCS LAB*.
- **Three Operational Node Categories:**
  1. **Governed Open Lab Nodes:** Devices assigned to a Lab that has an assigned Lab Faculty supervisor and is active (for example, `LAPTOP-IQ7I38PQ` inside `SOCS LAB`). These devices pool idle capacity for students *except* during the faculty member's booked class hours.
  2. **Closed Lab Nodes:** Devices placed in a Lab that currently has no managing faculty member (or is marked inactive), such as `SOCS LAB 2`. These remain visibly marked **`CLOSED (No Faculty)`** and are strictly barred from receiving or restarting student containers until faculty supervision is assigned.
  3. **Standalone Pool Nodes:** Devices not linked to any classroom lab (for example, `TSK`). Because they are dedicated compute nodes outside instructional rooms, they remain pooled 24/7 with no class timetable blocks.

---

## End-to-End Request Routing Flow

When a student sitting in a hostel opens a browser and interacts with a container running on a lab PC inside campus:

1. **Browser Loads UI:** Student requests the web portal; **Vercel CDN** returns the React application.
2. **Authentication & Scheduling:** Student signs in and launches a container; **Vercel UI** sends an HTTPS REST request to **Render Spring Boot**, which checks quotas, validates lab governance and timetables against **Neon PostgreSQL**, picks the optimal online lab machine, and dispatches a `CREATE_CONTAINER` frame down that machine's existing outbound **WSS** connection.
3. **Container Creation:** The **Python Agent** inside the campus lab receives the command, instructs the local **Docker Engine** to pull and start the isolated container, and reports the running status back to Render.
4. **Interactive Terminal or Web Access:**
   - For a shell, keystrokes travel **Browser -> Render WebSocket (`/ws/terminal`) -> Agent WebSocket (`/ws/agent`) -> Docker Container PTY**, and stdout flows immediately back in reverse.
   - For an exposed web server, traffic flows **Visitor Browser -> Cloudflare Edge HTTPS -> Agent `cloudflared` process -> Container's loopback host port**.
   - For a raw database connection, traffic flows **Local DBeaver / psql -> Student's `cc_tunnel_<port>.py` -> Render WebSocket (`/ws/tunnel`) -> Agent -> Container loopback port**.

---

## Institutional Cost Economics

By hosting only the lightweight control plane (Vercel + Render + Neon) in the cloud while executing all student containers on existing campus hardware:
- A 300-workstation campus deployment harvests roughly **660 virtual compute cores** and **2.6 TB of RAM** during idle hours (~55% availability).
- Provisioning equivalent capacity natively on public cloud providers (AWS/GCP) costs an estimated **INR 62.5 lakhs per year**, compared to **INR 1.5–3.3 lakhs per year** for the CampusCompute cloud control plane—delivering projected net savings exceeding **INR 59.2 lakhs annually (94–97% cost reduction)**.
