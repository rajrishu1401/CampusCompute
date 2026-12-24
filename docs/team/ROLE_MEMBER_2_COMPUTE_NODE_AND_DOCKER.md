# Member 2 (Cloud B) — Compute Node & Docker Study & Viva Guide

**Primary Role:** Compute Node & Docker  
**Main Ownership:** Python Agent Daemon, Two-Step Windows Installer, Docker Engine Control, 8-State Container Lifecycle, Kernel Isolation & OTA Updates

---

## 1. Your 30-Second Viva Pitch

> "I built the Campus Edge Execution layer—the Python Agent daemon, the Docker isolation runtime, and the Two-Step Windows Installer that turns ordinary Windows or Linux lab desktops into cloud compute nodes. My module manages the 8-state container lifecycle, isolates student workloads using cgroups and dropped Linux capabilities, recovers Docker automatically on Windows reboot before anyone logs in, reconciles live Docker state every 30 seconds, and self-updates over the air without touching running containers."

---

## 2. Core Engineering Concepts You Must Master

### A. OS-Level Virtualization vs. Hardware Virtualization (Containers vs. VMs)
- **Containers (Docker)** share the host kernel (via WSL2 Linux kernel on Windows or native kernel on Linux) while isolating processes via **Linux Namespaces** (separate process IDs, filesystem view, network stack) and **Control Groups (cgroups)** (hard caps on CPU cores, memory, and PIDs).
- This gives sub-5-second startup and minimal memory overhead so a standard 16 GB lab computer can host classroom use during the day and multiple student containers cleanly at night.

### B. Container Security Sandboxing (`DockerManager`)
Running untrusted student code on university computers requires strict containment:
- **Unprivileged Execution (`privileged=false`)** with **`--cap-drop=ALL`** and **`no-new-privileges`** blocks kernel module loading, raw packet sniffing, or root privilege escalation on the host.
- **Hard Resource Limits:** Every container gets exact Docker CPU quota, memory limit, memory+swap cap, and process bounds (`PIDs`) matching the student's chosen specs—blocking fork bombs or RAM exhaustion attacks.
- **Zero Host Filesystem Exposure:** Host drives (`C:\`, `D:\`, `/etc`) are never bind-mounted into student containers; ephemeral writes stay inside isolated overlay layers and bounded `/tmp` `tmpfs` mounts.
- **Loopback Port Publishing Only:** Exposed service ports bind dynamically onto **`127.0.0.1:<randomHostPort>`**, avoiding host port collisions across containers and preventing direct LAN access from other lab PCs.

### C. The 8-State AWS-Style Container Lifecycle
Unlike naive platforms that mark a container `RUNNING` immediately on click, CampusCompute updates database state **only after the agent confirms physical Docker execution**:
1. **`PENDING`:** Request accepted and validated by backend quota/scheduler.
2. **`CREATING`:** Host selected; backend dispatches `CREATE_CONTAINER`; agent pulls image and runs Docker container.
3. **`RUNNING`:** Agent returns `dockerContainerId` and dynamic port mappings; student terminal and tunnels become active.
4. **`STOPPING`:** Triggered by student, supervising Lab Faculty, Org Admin, or the 5-minute TTL expiration reaper.
5. **`STOPPED`:** Docker process halted; CPU/RAM capacity released back to the host device ledger (restartable if lab rules pass).
6. **`RESTARTING`:** Lab governance checks passed; agent restarts existing stopped container.
7. **`FAILED`:** Image pull error, startup crash, or unreachable agent; resources freed immediately with error diagnostics.
8. **`DELETED`:** Docker `rm -f` executed, all tunnels terminated, and record marked non-recoverable.

### D. Heartbeats & State Reconciliation (`docker ps` Sync)
- Every **30 seconds**, the agent samples host telemetry via `psutil` (CPU load %, free RAM, disk, agent version, Docker version) AND queries the Docker Engine for the exact list of **currently running Docker container IDs**.
- If a student runs `exit` on PID 1, crashes an app, or the host machine reboots mid-session, the next 30-second heartbeat detects the mismatch automatically—marking vanished containers `STOPPED` and reclaiming their CPU/RAM on the control plane.

### E. Windows Session-0 Isolation & Auto-Recovery
- Windows background services run in **Session 0** at boot—before any student logs onto the Windows desktop. Standard Docker Desktop waits for a user desktop login to start its daemon.
- **Our Solution:** The installer creates a SYSTEM-level Windows Scheduled Task (**`CampusComputeStartDocker`**) configured to run with highest privileges and **allowed to run even on battery power** (`AllowStartIfOnBatteries`). On startup, if Docker Engine is not responding, the agent triggers this task and waits cleanly for the named pipe (`npipe:////./pipe/docker_engine`) to come alive.

### F. Why the Windows Installer Uses Two Steps (`campuscompute_installer.exe`)
- Fresh lab PCs often take **10–15 minutes** to download/enable WSL2 and Docker Desktop. Previously, asking for the admin's **10-minute enrollment token** at the start caused tokens to expire before Docker finished installing.
- **Step 1 (Environment Setup):** Installs Docker/WSL2, Python runtime, `CampusComputeStartDocker` Scheduled Task, and registers the Windows Service (`NSSM`)—requiring **no token**.
- **Step 2 (Node Registration):** Only once Docker is healthy does the Tkinter GUI prompt for a fresh 10-minute token, exchange it for a persistent **`deviceSecret`**, write `config.yaml`, and start the agent service.

### G. Silent Over-The-Air (OTA) Updates (`updater.py`)
- When a new agent release ships, the running agent queries `/api/installer/agent-version`, downloads the release bundle ZIP, verifies Python compilation cleanly (`compileall`) inside a staging temp folder, swaps only the runtime source files—**never overwriting `config.yaml`, logs, or running student Docker containers**—and exits with a dedicated restart code so Windows NSSM/Linux systemd relaunches the updated code automatically.

---

## 3. Member 2 Viva Questions & Model Answers

1. **Q: How does the Python agent talk to Docker internally on Windows vs Linux?**  
   **A:** Via the official `docker-py` SDK connecting over local OS IPC—the **Named Pipe (`npipe`)** on Windows and the **Unix Domain Socket (`/var/run/docker.sock`)** on Linux—never exposing an unencrypted TCP Docker API port.

2. **Q: If a container exits inside Linux (`exit 0`) without the student clicking Stop, won't the backend think resources are still used?**  
   **A:** No. Every 30-second heartbeat includes the live `runningContainerIds` snapshot from Docker. Any container missing from that live list is automatically reconciled to `STOPPED` by the backend and its CPU/RAM ledger is freed.

3. **Q: Why did Docker fail to start after a Windows reboot when tested on laptops?**  
   **A:** Two reasons: Windows Services execute in non-interactive Session 0 before desktop login, and default Scheduled Tasks block execution if a laptop is on battery (`DisallowStartIfOnBatteries`). Our installer solves both using `CampusComputeStartDocker` with battery start enabled.

4. **Q: Why did you split the Windows installer into two steps?**  
   **A:** Installing WSL2 and Docker Desktop on a fresh PC frequently takes longer than the 10-minute security TTL of an enrollment token. Deferring token entry until after environment setup keeps token lifetimes short and secure while preventing onboarding failures.

5. **Q: What prevents a student container from consuming 100% of the lab PC's RAM and freezing the machine during class?**  
   **A:** Docker applies kernel cgroup memory and CPU quota limits supplied by the scheduler, alongside PID caps and bounded `/tmp` tmpfs mounts, guaranteeing hard ceilings regardless of what runs inside the container.

6. **Q: Does an OTA update kill currently running student containers?**  
   **A:** No. `updater.py` only swaps the Python agent source directory and preserves `config.yaml` and the Docker daemon state; containers keep running inside Docker Engine while the agent process restarts cleanly and re-syncs over WebSocket.

7. **Q: Why bind exposed container ports to `127.0.0.1` instead of `0.0.0.0`?**  
   **A:** Binding to `0.0.0.0` would expose raw student servers and databases across the shared university LAN. Binding strictly to loopback `127.0.0.1` ensures traffic enters *only* through authenticated Cloudflare Quick Tunnels or the JWT-verified `/ws/tunnel` bridge.

8. **Q: How did you verify the agent code with automated tests?**  
   **A:** Through **6 unit tests** in `test_agent_core.py` using Python `unittest`, verifying secret persistence, hardened Docker launch flags (`cap-drop`, resource limits), and tunnel management, alongside multi-device live runs on `LAPTOP-IQ7I38PQ`, `DESKTOP-VAQKV4S`, and `TSK`.
