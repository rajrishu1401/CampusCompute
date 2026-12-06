# 06 — Complete Features Guide Across All Portals

CampusCompute delivers role-specific portals tailored automatically from a user's authenticated JWT role. This guide catalogs every implemented feature across each user workspace.

---

## 1. Student Portal (`/student`)

### A. Student Dashboard
- Displays live personal quota consumption counters (**Running Containers / Max Containers**, **Allocated CPU / Max CPU**, **Allocated RAM / Max RAM**).
- Summarizes active running workloads, expiring lifetimes, and quick-navigation shortcuts to containers and availability tools.

### B. Container Launcher & Presets (`/student/containers`)
- **One-Click Workload Presets:** Students can select curated presets with sensible image, port, and command defaults:
  - **Ubuntu Shell** (general Linux experimentation & C/C++/CLI programming)
  - **Nginx Web** (static & reverse-proxy hosting on port `80`)
  - **Python HTTP** (rapid Python web/API testing on port `8000`)
  - **PostgreSQL DB** (database projects pre-bound on port `5432`)
  - **Node.js App** (JavaScript/Express backend services on port `3000`)
  - **Custom Docker Image** (any public Docker Hub image)
- **Resource & Lifetime Controls:** Configurable sliders/inputs for **1–8 CPU Cores**, **1–16 GB RAM**, **10–100 GB Disk**, **Exposed Ports CSV**, **Environment Variables**, **Custom Startup Command**, and **Required Duration** (`30m`, `1h`, `2h`, `4h`, `8h`, `12h`, `24h`, or custom `5–10,080` minutes).
- **Real-Time Status & Lifecycle Actions:** Live badges across 8 AWS-style states (`PENDING`, `CREATING`, `RUNNING`, `STOPPING`, `STOPPED`, `RESTARTING`, `FAILED`, `DELETED`), plus **Terminal**, **Public Access**, **Stop**, **Restart** (guarded against booked/closed labs), and **Delete**.
- **Inline Diagnostic Feedback:** Displays actionable failure reasons if a requested lifetime clashes with a lab booking or exceeds remaining node capacity.

### C. Public Access & Browser Terminal
- **HTTPS Quick Tunnel Generation:** Click **Expose Port** to provision a live `https://*.trycloudflare.com` URL for any HTTP container port.
- **TCP Bridge Downloader:** One-click script generator (`cc_tunnel_<port>.py`) to connect DBeaver/psql/SSH securely to non-HTTP services over WebSockets.
- **In-Browser Shell (`/student/terminal/:containerId`):** Responsive full-screen `xterm.js` PTY terminal session with automatic WebSocket reconnection and keepalives.

### D. Resource & Time Availability Explorer (`/student/availability`)
- **Summary Cards:** Live counts of **Available Nodes Right Now**, **Best Single Node Free Now (Cores & RAM)**, **Paused / Unavailable Breakdown (`booked`, `closed`, `offline`)**, and **Your Remaining Student Quota**.
- **Duration Matrix Table:** Instant comparison of **Eligible Nodes**, **Max CPU Cores**, **Max RAM**, and **Max Disk** available right now for each lifetime tier (`30m` to `24h`), paired with a **Use Duration** shortcut that opens the Container Launcher pre-filled.
- **48-Hour Node Timeline (Gantt Strips):** Visual per-node timeline across the next 48 hours highlighting free `From -> To` windows, upcoming faculty classes, closed labs, and offline PCs.
- **Earliest Window Feasibility Finder:** Custom search form allowing students to enter desired CPU, RAM, Disk, and Duration minutes to compute the **earliest exact launch slot** across all campus nodes.

---

## 2. Lab Faculty Portal (`/faculty`)

### A. My Labs & Timetable Governance (`/faculty`)
- **Overview Counters:** Total **Assigned Labs**, **Managed Lab Devices**, and **Labs Booked Right Now**.
- **Assigned Lab Cards:** Each managed lab displays building/room/department metadata, live **`OPEN (Pooling Active)`** vs. **`BOOKED NOW`** status pills, and online/offline status chips for every computer inside that room.
- **One-Time & Recurring Bookings:** Faculty schedule one-time events (e.g., *Placement Online Assessment*, *Mid-Term Practical*) or **weekly recurring weekday lab slots** cleanly in their local browser timezone. Deleting or transferring faculty ownership never erases lab schedules.

### B. Lab Containers Governance (`/faculty/containers`)
- Dedicated container management console scoped strictly to **containers running on devices inside laboratories assigned to that faculty member** (containers on other instructors' labs or standalone nodes are hidden).
- Allows faculty to inspect active student workloads, CPU/RAM footprint, owner details, and **Stop** or **Delete** running/stopped containers cleanly if a classroom session requires immediate reclamation.

---

## 3. Organization Administrator Portal (`/admin`)

### A. Cluster Dashboard
- Real-time institutional utilization meters (total physical CPU/RAM/Disk, currently used resources, online/offline PC ratio, and running container totals).
- **One-Click CSV Utilization Export:** Downloads a structured report of cluster health and resource distribution for administrative auditing.

### B. Compute Devices Management
- **2-Step Node Token Generation:** Issues 10-minute single-use enrollment tokens and provides the Windows `.exe` installer download link.
- **Hardware Telemetry Table:** Displays OS, CPU cores, RAM, disk, live CPU load %, Docker version, Agent version, last heartbeat timestamp, and online status.
- **Lab Assignment Chips:** Assign or detach any registered device cleanly between Computer Labs or return it to standalone 24/7 pool operation.

### C. Computer Labs Management
- **Create Labs with Optional Faculty:** Admins can create rooms with or without an initial Lab Faculty member. Labs without faculty remain visibly marked **`CLOSED (No Faculty)`** and block student scheduling automatically.
- **Assign / Transfer Faculty with Confirmation:** Selecting another faculty member displays a confirmation dialog explaining lab supervision transfer while preserving existing timetable schedules.
- **Safe Lab Removal:** Detaches associated devices and clears assignments gracefully.

### D. Lab Faculty & Student Cohort Onboarding
- **Single Account & Bulk CSV Upload:** Admins can create individual faculty/student accounts or upload CSV rosters in bulk, receiving a downloadable table of generated **temporary passwords** (`mustChangePassword = true`).
- **Assign Lab Dropdown (Faculty Page):** Shows all unassigned labs as well as labs assigned to *other* faculty (excluding labs already assigned to the current row) for smooth single-click assignment or confirmed transfer.

### E. Organization Container Monitor
- Full org-wide visibility across all student containers, enabling admins to filter, inspect, stop, or delete any container across any lab or standalone node.

---

## 4. Root Super-Administrator Capabilities
- Multi-tenant platform onboarding across separate universities/institutions (`Organizations`).
- Per-organization default student quota configuration (max concurrent containers, max CPU cores, max RAM allocation) and global system health oversight.
