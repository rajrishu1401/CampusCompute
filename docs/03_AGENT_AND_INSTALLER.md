# 03 — How the Compute Agent & Windows Installer Work

The **Compute Agent** is the bridge between the centralized cloud control plane and physical university laboratory workstations. Rather than converting campus PCs into dedicated headless Linux racks, CampusCompute runs as an autonomous background service directly on existing lab desktops and laptops.

---

## Part 1: How the Compute Agent Works

### 1. Outbound-First Architecture (No Firewall Rules Needed)
Laboratory PCs almost always sit inside institutional LANs behind campus NAT routers and strict firewalls that block incoming external traffic. To eliminate network configuration:
- When the agent boots, it initiates a **persistent outbound encrypted WebSocket connection** (`/ws/agent`) over HTTPS port `443` toward the cloud control plane.
- Because the machine dials out rather than waiting for inbound connections, every command (`CREATE_CONTAINER`, `STOP_CONTAINER`, `RESTART_CONTAINER`, `DELETE_CONTAINER`, `EXPOSE_PORT`, `UPDATE_AGENT`, terminal streams, and TCP tunnel traffic) rides safely down that pre-established encrypted channel.
- If network connectivity drops temporarily, the agent automatically executes exponential-backoff reconnection and re-registers its live state cleanly upon reconnect.

### 2. Modular Edge Daemon Design
The Python agent cleanly divides responsibilities into five specialized runtime components:

| Component | Conceptual Responsibility |
| :--- | :--- |
| **Main Orchestrator** | Coordinates startup recovery, configuration validation, authentication handshakes, incoming control messages, and graceful shutdown. |
| **WebSocket Client** | Sustains the encrypted bidirectional session with the Render backend, multiplexes JSON frames, and handles keepalives/reconnects. |
| **System Telemetry Monitor** | Reads physical CPU core counts, live CPU load percentages, total/free RAM, total/free disk space, OS hostname, and software versions. |
| **Docker Manager** | Interacts with the local Docker Engine via named pipe (Windows) or Unix socket (Linux) to pull images, launch hardened containers, inspect port maps, and clean up exited workloads. |
| **Terminal & Tunnel Managers** | Attaches interactive PTY shells into running containers for browser consoles, spawns `cloudflared` HTTPS quick tunnels, and relays multiplexed raw TCP socket frames. |
| **OTA Self-Updater** | Periodically checks the backend version endpoint, verifies newer agent releases, replaces runtime files safely, and signals the service wrapper to restart without disturbing running containers or node identity. |

### 3. Windows Session-0 Recovery & Docker Auto-Start
A notorious challenge on Windows lab computers is **Session-0 Isolation**:
- When a lab PC powers on or reboots overnight before any student logs into the Windows desktop, background Windows Services start in non-interactive **Session 0**.
- Standard Docker Desktop installations normally wait for an interactive user desktop login to launch.
- To solve this cleanly, CampusCompute installs a system-level **Windows Scheduled Task** (`CampusComputeStartDocker`) configured to launch Docker with highest privileges and **allowed to run even on battery power** for laptops.
- On startup, if the local Docker daemon is unreachable, the agent automatically triggers this Scheduled Task and waits cleanly for the engine to initialize before advertising `ONLINE` availability to students.

### 4. Heartbeats, State Drift Prevention & Reconciliation
- **30-Second Telemetry Loop:** Every 30 seconds, the agent pushes a heartbeat containing live host hardware telemetry (`cpuLoadPercent`, memory/disk metrics, agent version, Docker engine version) plus the exact list of **currently running Docker container IDs** (`docker ps`).
- **Automated State Reconciliation:** If a process inside a container exits abnormally, a student crashes the shell, or an external reboot stops Docker, the control plane detects the discrepancy immediately during the next heartbeat, transitions orphaned `RUNNING` rows to `STOPPED`, and returns reserved CPU/RAM capacity back to the lab pool.
- **90-Second Offline Detection:** If the cloud control plane misses heartbeats for more than 90 seconds, it automatically marks the device `OFFLINE` so no new student workloads are scheduled onto a powered-off machine.

### 5. Security Sandboxing Inside Every Container
Student workloads execute directly on institutional machines, so strict kernel containment is mandatory:
- **Linux Capability Drop:** Containers start unprivileged (`privileged=false`) with all dangerous kernel capabilities dropped (`cap-drop=ALL`) and privilege escalation disabled (`no-new-privileges`).
- **Hard Cgroup Limits:** CPU cores, memory limits, and PID bounds are strictly enforced by the Docker Engine so an infinite fork bomb or memory leak inside a student container cannot freeze the physical lab PC.
- **Bounded Scratch Storage & Network Isolation:** Containers attach isolated bridge network namespaces and constrained `/tmp` tmpfs mounts, with zero read/write access to the host Windows drives (`C:\`, `D:\`) or institutional directories.

### 6. Zero-Downtime Over-The-Air (OTA) Updates
Campus administrators cannot walk across hundreds of lab PCs whenever new features ship. CampusCompute automates fleet upgrades safely:
1. The agent queries the backend's `/api/installer/agent-version` endpoint or receives an `UPDATE_AGENT` control command.
2. It compares semantic version numbers and downloads the signed release ZIP over TLS.
3. After running a pre-swap Python syntax/compilation verification check in a temporary staging directory, it replaces the application source files while deliberately preserving `config.yaml` (device credentials), local logs, and all running student Docker containers.
4. The agent exits cleanly with a dedicated restart signal code so Windows NSSM / Linux systemd immediately boots the updated version.

---

## Part 2: How the Two-Step Windows Installer Works

Onboarding new machines in academic labs had to solve two real-world hurdles: IT admins need a one-click GUI experience, and installing Docker + WSL2 on a brand-new Windows machine often takes **10–15 minutes**, which used to expire short-lived registration tokens before setup even finished.

### Why Enrollment Uses Two Separate Steps

| Stage | What Happens | Security Benefit |
| :--- | :--- | :--- |
| **Step 1: Environment Provisioning** | Installs/verifies WSL2 and Docker Desktop/Engine, installs the Python agent runtime & dependencies, creates `CampusComputeStartDocker` Scheduled Task (including battery execution), and registers the background Windows Service. | No sensitive token is needed yet; long network downloads of Docker/WSL cannot cause timeouts. |
| **Step 2: Fresh Node Registration** | Once Docker is verified ready, the installer GUI prompts for a fresh **10-minute Single-Use Enrollment Token** generated by the Organization Admin. The agent submits the token along with the machine's hostname and OS signature. | The 10-minute token is immediately marked **used** on the server and cannot be replayed. |

### Token-to-Secret Exchange
When Step 2 completes successfully:
1. The backend validates that the enrollment token belongs to the target organization, is unconsumed, and has not crossed its 10-minute expiration deadline.
2. The backend creates a persistent `Device` entity, marks the token consumed, and returns a long-lived cryptographic **`deviceSecret`**.
3. The installer writes the `deviceId` and `deviceSecret` cleanly into the agent's protected local configuration (`config.yaml`), and starts the background Windows Service.
4. On every subsequent reboot forever afterward, the agent authenticates exclusively using its persistent `deviceSecret` without ever needing another admin token.
