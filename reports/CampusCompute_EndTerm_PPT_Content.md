# CampusCompute — End-Term Evaluation Presentation (12 Slides)

**Aligned With:** UPES SoCS Project Evaluation Rubric (End-Term: 50 Marks + Core Computational Skills: 15 Marks)  
**Target Timing:** 12–15 Minutes (~1 minute per slide + Live Demo / Q&A)  
**Team Split (Recommended for Soft Skills – 10 Marks):**
- **Kuldeep Chaudhary (`R2142231020`):** Slides 1, 4, 8, 12 (Architecture, Deployment & Wrap-up)
- **Rishu Raj (`R2142230992`):** Slides 5, 6 (Scheduling Algorithm & 48h Sweep-Line Availability Engine)
- **Daksh Mehrotra (`R2142231932`):** Slides 7, 9 (Core Computational Skills: OS/Docker, Networking/Tunnels & Exception Handling)
- **Krishna Bisht (`R2142231009`):** Slides 2, 3, 10, 11 (Problem/ROI, RBAC & Faculty Governance, Test Cases & Future Scope)

---

## Diagrams Selected for Presentation (5 of 12 — Minimal & High-Impact)

| Slide | Diagram PNG (`reports/diagrams/`) | Purpose Against Rubric |
| :--- | :--- | :--- |
| **Slide 4** | `1_system_architecture.png` | 3-Tier Cloud-Hybrid Architecture & Outbound WSS Model |
| **Slide 5** | `3_scheduling_algorithm.png` | Reference Algorithm, Guard Conditions & Weighted Scoring |
| **Slide 6** | `12_availability_timeline.png` | 48h Sweep-Line Solver & Timetable Governance |
| **Slide 7** | `7_ipc_communication.png` | Core CS Skills: IPC, WebSockets, Docker Sockets & Tunnels |
| **Slide 8** | `6_deployment_architecture.png` | Implementation & Live Cloud + Physical Lab Deployment |

---

## Slide 1: Title Page
**Visual Layout:** Clean UPES navy/white theme with centered UPES logo (`reports/upes_logo.png`) and dark accent header bar.

- **Title:** **CAMPUSCOMPUTE**
- **Subtitle:** *A Private Academic Cloud for Utilizing Idle Laboratory Resources*
- **Evaluation:** B.Tech Computer Science & Engineering — Major Project End-Term Presentation
- **Presented By:**
  - Kuldeep Chaudhary (`R2142231020`) — FullStack AI
  - Rishu Raj (`R2142230992`) — CCVT
  - Daksh Mehrotra (`R2142231932`) — CCVT
  - Krishna Bisht (`R2142231009`) — CCVT
- **Under the Guidance of:** **Dr. Mohd. Hanief Wani**, Assistant Professor, School of Computer Science, UPES
- **Department & Date:** Department of Systemics, SoCS, UPES, Dehradun | **December – 2026**

> **Speaker Notes:** Keep introduction under 25 seconds. State the one-line value proposition immediately: converting dormant evening/weekend campus lab PCs into a timetable-safe private student container cloud.

---

## Slide 2: Problem Statement, Motivation & Economic Impact
**Rubric Focus:** *Theoretical Knowledge (5 Marks) — Problem Statement, Requirement Analysis & Comparative Edge*

### Left Column — The Institutional Problem
- **60–75% Idle Hardware:** University lab workstations (8–16 cores, 16–64 GB RAM) remain unused ~120+ hours/week outside daytime classes (09:00–17:00).
- **Student Bottlenecks:** High personal AWS/GCP bills, credit-card barriers, and weak student laptops for Docker, PostgreSQL, and backend stacks.
- **Why Existing Solutions Fail:**
  - *Public Cloud:* Recurring cost & billing gates.
  - *OpenStack / Bare-Metal K8s:* Dedicated racks + loses Windows labs.
  - *Direct SSH:* Blocked behind campus NAT/firewalls; risks daytime class interference.

### Right Column — Quantified Value (300-PC Campus Model)
| Metric | Value |
| :--- | :--- |
| **Harvested Compute Pool** | **~660 vCPUs & ~2.6 TB RAM** (at 55% idle window) |
| **Public Cloud Equivalent** | **INR 62.5 Lakhs / year** (AWS EC2 / Lightsail baseline) |
| **CampusCompute Operating Cost** | **INR 1.5 – 3.3 Lakhs / year** (Control plane only) |
| **Net Institutional Savings** | **> INR 59.2 Lakhs / year (94–97% cost reduction)** |

> **Speaker Notes:** Emphasize Requirement Analysis from the SRS: *zero CAPEX on new servers* and *zero disruption to daytime instruction* are our two non-negotiable constraints.

---

## Slide 3: System Objectives & Four-Role Capabilities
**Rubric Focus:** *Theoretical Knowledge (5 Marks) & Final Product Justifying Objectives*

### Four Isolated Workspaces (RBAC via Stateless JWT)
1. **Student Portal**
   - Launch hardened containers via curated presets (`Ubuntu`, `Nginx`, `Node.js`, `Python`, `PostgreSQL`) & custom CPU/RAM/duration.
   - Pre-check **48h Availability Explorer** (Duration Matrix + Earliest Window Finder) before submission.
   - Access **in-browser `xterm.js` shell**, one-click **Cloudflare HTTPS URLs**, and **`cc_tunnel_<port>.py`** TCP database bridge.
2. **Lab Faculty Portal**
   - Book one-time or weekly recurring class timetables with explicit browser **IANA `ZoneId`** (`Asia/Kolkata`).
   - View live **Open / Booked** lab cards and **Stop / Delete student containers** running strictly on hardware inside their assigned labs.
3. **Organization Admin Portal**
   - Create labs (optional faculty; `CLOSED` until assigned), run **confirmation-protected faculty transfers** preserving bookings.
   - Bulk-upload student/faculty **CSV cohorts**, enforce per-student quotas, export CSV metrics, and issue **10-min agent onboarding tokens**.
4. **Compute Edge Agent & Root Admin**
   - Automated **Session-0 Windows Service** + Docker recovery, 30s heartbeats, OTA ZIP updates, and multi-tenant org provisioning.

> **Speaker Notes:** Highlight the newest governance requirement: Lab Faculty have full Stop/Delete visibility *only* for containers executing inside labs they supervise, enforced cleanly at both the JPQL query layer and service access check.

---

## Slide 4: High-Level System Architecture
**Rubric Focus:** *Design Justification & Modularity*  
**Visual to Include:** `reports/diagrams/1_system_architecture.png` *(placed prominently on 65% of slide width)*

### Key Architectural Highlights (35% Sidebar)
- **Presentation Tier (Vercel CDN):** React 18 + Material UI v5 + Redux Toolkit + `xterm.js`.
- **Control Plane (Render):** Java 17 / Spring Boot 3.2 REST APIs, adaptive scheduler, WebSocket mux, 5-min TTL reaper.
- **Persistence (Neon PostgreSQL 15+):** Managed TLS database via HikariCP pooling + boot-time constraint sync.
- **Campus Edge (Behind NAT):** Python 3.11+ agents initiate **outbound-only `WSS 443`** + `cloudflared` quick tunnels—zero router/firewall changes required.

> **Speaker Notes:** Point out why outbound WebSockets matter: campus PCs sit behind institutional NAT without static public IPs. Because agents dial out over TLS port `443`, IT teams never open inbound firewall ports.

---

## Slide 5: Adaptive Scheduling Algorithm & Code Logic
**Rubric Focus:** *Computational Knowledge (5 Marks) — Algorithm, Guard Conditions & Code Token Explanation*  
**Visual to Include:** `reports/diagrams/3_scheduling_algorithm.png` *(left/right split with scoring breakdown)*

### Hard Governance Gates (`AdaptiveSchedulerStrategy` & `SchedulerService`)
1. **Standalone Bypass:** `device.getLab() == null` $\rightarrow$ pooled 24/7.
2. **Active & Assigned Gate:** Rejects if `!lab.getIsActive()` or `lab.getFaculty() == null` (`CLOSED`).
3. **Full-Duration Overlap Gate:** Validates entire `[now, now + lifetimeMs]` window against one-time & recurring **IANA `ZoneId`** reservations (enforced identically on **Stop $\rightarrow$ Restart**).
4. **Capacity Fit:** Filters by unallocated CPU, RAM, Disk, and `90s` heartbeat liveness.

### 5-Factor Composite Node Score (`0.0 – 1.0`)
$$\text{Score} = 0.30\,\text{CPU}_{\text{free}} + 0.30\,\text{RAM}_{\text{free}} + 0.20\,\text{Load}_{\text{inv}} + 0.15\,\text{Res}_{\text{prox}} + 0.05\,\text{Rel}$$

- **Java Computational Defense (for Evaluator Questions):** Uses `Stream.filter()`, defensive floating-point tolerance (`+ 0.05` GB RAM margin), `Comparator.comparingDouble(Score::getValue).reversed()`, and throws diagnostic `NoDeviceAvailableException`.

> **Speaker Notes:** Be ready to explain every term in `AdaptiveSchedulerStrategy.java`: why `ReservationProximity` (0.15) prefers nodes with the longest upcoming free window so containers aren't placed right before a class starts.

---

## Slide 6: 48-Hour Sweep-Line Availability Engine
**Rubric Focus:** *Computational Knowledge (5 Marks) & Data Structures*  
**Visual to Include:** `reports/diagrams/12_availability_timeline.png`

### Converting Trial-and-Error into Deterministic Placement
- **Sweep-Line Event Algorithm (`AvailabilityService`):**
  1. Collects all boundary timestamps `Instant` over `[now, now + 48h]` from lab reservations + active `Container.expiresAt` events.
  2. Sorts boundaries ($O(E \log E)$) and computes piecewise free CPU/RAM/Disk segments per node (`FREE` / `BOOKED` / `CLOSED` / `OFFLINE`).
- **Three Student Decision Tools (< 5 ms Server Compute):**
  - **Duration Matrix (`30m` – `24h`):** Exact max feasible CPU, RAM, and Disk guaranteed for each duration.
  - **48h Gantt Strips:** Visual timeline showing active containers vs scheduled faculty classes.
  - **Earliest Window Finder (`findFeasibleSlots`):** Walks contiguous `FREE` segments meeting specs and pre-fills the launch modal with one click (*Use Duration*).

> **Speaker Notes:** Highlight the time complexity ($O(E \log E)$ where $E$ is boundary events) and explain how "Paused" (Stopped) container allocations still hold disk space until deleted or expired.

---

## Slide 7: Core Computational Skills — OS, DBMS, Concurrency & IPC
**Rubric Focus:** *Core Computational Skills (15 Marks — Exclusive, No Moderation / O-Grade Decider!)*  
**Visual to Include:** `reports/diagrams/7_ipc_communication.png`

### Four Core Computer Science Pillars Implemented in Code
| CS Domain | Implementation in CampusCompute |
| :--- | :--- |
| **OS & Kernel Isolation** | Linux **cgroups** (`cpu_quota`, `mem_limit`, `pids_limit`), `--cap-drop=ALL`, `no-new-privileges`, loopback `127.0.0.1` binding; Windows **Session-0** recovery via SYSTEM Scheduled Task (`CampusComputeStartDocker`). |
| **Networks & IPC** | Layer-7 **WebSocket (`RFC 6455`)** multiplexing (`/ws/agent`, `/ws/terminal`, `/ws/tunnel`), **PTY** streaming (`xterm.js`), `cloudflared` HTTPS proxies, and base64 **TCP-over-WS** (`cc_tunnel_<port>.py`). |
| **DBMS & JPA Queries** | ACID Neon PostgreSQL (`Long` PKs), **HikariCP** pooling, N+1-free **`LEFT JOIN FETCH`** in `findByDeviceLabFacultyIdWithDetails`, nullable `lab_id` / `faculty_id` constraints, startup `pg_constraint` reconciliation. |
| **Concurrency & Scheduling** | Java `@Scheduled` 5-min expiration reaper + 90s offline detector; sliding-window IP **`ConcurrentHashMap`** limiter (`HTTP 429`); Python **`asyncio`** event loops + non-blocking subprocess pipes. |

> **Speaker Notes:** **CRITICAL SLIDE FOR GRADE `O`.** Explicitly walk the panel through these exact CS primitives: cgroups/capabilities (OS), WebSockets/PTY/TCP mux (Networks/OSI), `LEFT JOIN FETCH` & `pg_constraint` (DBMS), and `asyncio` / thread-safe sliding-window locks (Concurrency).

---

## Slide 8: Production Deployment & Two-Step Node Onboarding
**Rubric Focus:** *Test Case Rubric — Project Implementation & Deployment*  
**Visual to Include:** `reports/diagrams/6_deployment_architecture.png`

### Cloud-Hybrid Topology & Two-Step Lab Installer
- **Managed Cloud Control Plane:** Frontend on **Vercel**, Backend on **Render**, DB on **Neon**, Agent binaries/OTA ZIPs on **GitHub Releases**.
- **Validated Physical Campus Hosts:** Heterogeneous Windows nodes (`LAPTOP-IQ7I38PQ`, `DESKTOP-VAQKV4S`, `TSK`, `SOCS LAB 2`).
- **Solving Real Lab Onboarding Failure (Two-Step GUI Installer `installer.exe`):**
  - *Problem Solved:* Downloading WSL2 + Docker on fresh lab PCs took 10–15 mins, expiring 10-min admin enrollment tokens mid-install.
  - *Solution:* **Step 1** installs WSL2, Docker, `CampusComputeStartDocker` task, and NSSM Windows service with **no token**. **Step 2** prompts for a fresh token *only after* Docker passes health verification.
- **Zero-Touch OTA Updater (`updater.py`):** Stages ZIP updates, verifies syntax via `compileall`, preserves `config.yaml` and running containers, and restarts service cleanly.

> **Speaker Notes:** Mention that onboarding any fresh university Windows desktop takes under 5 minutes when Docker/WSL is cached, and OTA updates keep agents synchronized across 300+ machines without manual IT visits.

---

## Slide 9: Exception Handling & Production Resilience
**Rubric Focus:** *Test Case (10 Marks) — Exception Handling Techniques*

| Failure Scenario / Bug Found | Root Cause Identified | Implemented Defense & Exception Handling |
| :--- | :--- | :--- |
| **Unschedulable Request** | Insufficient resources, closed lab, or class overlap | Throws pinpointed **`NoDeviceAvailableException`** stating exact blocker (`CLOSED`, `BOOKED`, or spec cap). |
| **Cloud UTC vs IST Drift** | Server runs in UTC; campus runs in IST (`+05:30`) | Persists browser **IANA `timeZone`** on every reservation; evaluates weekly recurrences via `ZoneId`. |
| **Session-0 Docker Hang** | NSSM boots before desktop login; Docker Desktop skips startup on battery | SYSTEM task **`CampusComputeStartDocker`** (`DisallowStartIfOnBatteries=false`) + Named Pipe health loop. |
| **Enum `CHECK` Mismatch** | Adding `FACULTY` role failed against old Neon schema constraints | **`SchemaConstraintInitializer`** queries `pg_constraint` at boot and updates constraints idempotently. |
| **State Drift / Dead Nodes** | Host crash or manual `docker rm` desyncs DB status | Agents push live **`docker ps` IDs every 30s**; 90s silence triggers **`OFFLINE`**; 5-min reaper cleans expired TTLs. |
| **Brute-Force / Auth Hardening** | Credential stuffing & generic default CSV passwords | Sliding **5 attempts/min/IP $\rightarrow$ `HTTP 429`**, 10-round BCrypt, CSP headers, forced 1st-login rotation. |

> **Speaker Notes:** Evaluators explicitly check exception handling! Emphasize that every defense above was discovered and hardened during live physical multi-host testing—not just textbook `try/catch`.

---

## Slide 10: Test Cases (Success/Failure) & SLA Benchmarks
**Rubric Focus:** *Test Case (10 Marks) — Viable Test Cases Validating Accuracy*

### Automated Verification Summary (`26 / 26` Passing + Production UI Build)
| Test Suite / Validation | Tool / Scope | Result |
| :--- | :--- | :--- |
| `AdaptiveSchedulerStrategyTest` | JUnit 5 + Mockito (5-factor weights, closed/no-faculty blocks) | **5 / 5 Passed** |
| `LabAndFacultyManagementTest` | JUnit 5 + Mockito (optional faculty, transfer keeping bookings, RBAC) | **7 / 7 Passed** |
| `AuthRateLimiterAndAccessTest` | JUnit 5 + Mockito (`5/min HTTP 429` throttle, portal isolation) | **3 / 3 Passed** |
| `QuotaServiceTest` | JUnit 5 + Mockito (concurrent containers, CPU/RAM caps, org isolation) | **5 / 5 Passed** |
| `test_agent_core.py` & Vite Build | Python `unittest` (`secret`, Docker flags, tunnel) & `npm run build` | **6 / 6 + Build Pass** |

### Physical Multi-Device Success & Failure Scenarios + SLAs
- **Failure Case 1 (Timetable Overlap):** Booking `SOCS LAB` ("Placement OA", 18:00–19:00 IST) **rejected** a 1h launch at 17:30 and blocked restarting a stopped container inside that window; a 25m launch finishing before 18:00 **succeeded**.
- **Failure Case 2 (Closed Lab & Faculty Isolation):** Unassigned `SOCS LAB 2` blocked all pooling (`CLOSED`); Lab Faculty could stop containers in `SOCS LAB` while seeing **zero access** to standalone node `TSK`.
- **Observed Benchmarks:** Control-plane REST **< 150 ms** | 48h Sweep-Line **< 5 ms** | LAN Web Terminal **< 50 ms** | Quick Tunnel spin-up **5–15 s**.

> **Speaker Notes:** Present both **positive (success)** and **negative (failure)** cases cleanly—this directly hits *"validate accuracy of the project with the help of test cases (success/failure scenarios)"* from page 9 of the rubric.

---

## Slide 11: Limitations, Future Roadmap & Conclusion
**Rubric Focus:** *Final Product Assessment & Engineering Maturity*

### Current Technical Limitations
- **Ephemeral Container Storage:** Data resides in local Docker overlay/tmpfs layers and resets upon container deletion or TTL expiration.
- **Single-Node Affinity:** Running containers cannot migrate live if a physical lab PC powers off unexpectedly.
- **CPU/RAM-Only Quotas:** Discrete NVIDIA GPU / VRAM allocation is not yet scheduled.

### Phased Enhancement Roadmap
- **Short-Term (3–6 Months):** 10-minute WebSocket classroom pre-emption warnings + Prometheus & Grafana cluster telemetry dashboards.
- **Medium-Term (6–12 Months):** Networked NFS / MinIO S3 `/workspace` persistent volumes + `nvidia-smi` GPU/CUDA scheduling tier.
- **Long-Term Vision (1–2 Years):** Multi-host overlay networking & CRIU live container checkpoint migration before scheduled classes.

### Conclusion
- Delivered a complete, production-deployed, **94–97% cheaper** private academic cloud uniting **Spring Boot 3.2, React 18, Neon PostgreSQL, Python Agents, Docker, and Cloudflare Tunnels**, backed by full SRS, 43-page UPES Final Report, and 26 passing unit tests.

---

## Slide 12: Thank You & Questions
**Visual Layout:** Clean closing slide with CampusCompute summary strip and team roll numbers.

- **Thank You!**
- *Questions & Live Demonstration*
- **CampusCompute Team — Department of Systemics, SoCS, UPES**
  - Kuldeep Chaudhary (`R2142231020`) | Rishu Raj (`R2142230992`)
  - Daksh Mehrotra (`R2142231932`) | Krishna Bisht (`R2142231009`)
- **Project Guide:** Dr. Mohd. Hanief Wani
- **Deliverables Ready for Evaluation:** Live Hosted Portal, Campus Physical Edge Nodes, SRS, Test Suites (`26/26`), and UPES End-Term Report PDF.
