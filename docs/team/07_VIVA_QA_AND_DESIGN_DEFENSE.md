# 07 — Viva Q&A & Engineering Design Defense

This guide prepares your team for tough viva questions asked by internal faculty and external examiners—focusing on **architectural trade-offs**, **database relationships**, **failure edge cases**, **security boundaries**, **verification evidence**, and **honest system limitations**.

---

## Part 1: Architecture & "Why X Over Y?" Questions

### Q1. Why use Docker containers instead of full Virtual Machines (VMware, VirtualBox, KVM)?
- **Concept:** Campus lab desktops typically have **8–16 GB RAM** and continue running Windows for daytime classes. A full VM reserves static multi-gigabyte RAM allocations per guest OS and takes 30–90 seconds to boot a kernel.
- **Why Docker Won:** Docker shares the underlying Linux kernel (via WSL2 on Windows), starts containers in seconds, isolates CPU/RAM dynamically with cgroups, and consumes negligible idle overhead—allowing multiple students to share a single idle workstation safely without slowing down the machine.

### Q2. Why keep Scheduling, Availability, and WebSockets in one Spring Boot control plane instead of splitting into microservices (Kafka, Redis, separate Availability service)?
- **Concept:** Splitting a college project across five separate cloud services adds network hops, cold-start failures, serialization latency, and extra monthly hosting bills.
- **Why Modular Control Plane Won:** Computing a 48-hour sweep-line availability timeline needs live WebSocket session presence (which lab agents are connected right now) alongside PostgreSQL `Device`, `Container`, and `Reservation` tables. Keeping `SchedulerService`, `AvailabilityService`, and WebSocket handlers in one Spring Boot JVM executes full-cluster availability checks in **under 5 milliseconds** with zero distributed cache inconsistency.

### Q3. Why write the Compute Agent in Python instead of Java or C++?
- **Why Python Won:** On Windows and Linux hosts, Python offers official Docker SDK bindings (`docker-py`), cross-platform OS metrics (`psutil`), built-in `asyncio` WebSocket networking, zero-install standalone `.exe` compilation via **PyInstaller**, and built-in **Tkinter** GUI support for the two-step installer—all in a tiny footprint compared to shipping a second JVM on every lab desktop.

### Q4. Why do Agents dial out via WebSockets instead of the backend connecting to lab PCs via SSH or REST?
- **Concept:** Campus workstations sit inside university LANs behind NAT routers and institutional firewalls that block incoming internet traffic.
- **Why Outbound WebSocket Won:** Because the agent opens a persistent **outbound** encrypted WebSocket (`wss://.../ws/agent`) over port `443` toward Render, university IT admins do not need to assign public IPs, configure port-forwarding, or open incoming firewall rules. Once open, the cloud control plane pushes commands down that existing channel immediately.

### Q5. Why use PostgreSQL (Neon) instead of a NoSQL database like MongoDB?
- **Why PostgreSQL Won:** CampusCompute enforces strict financial-style accounting for limited CPU cores, RAM bytes, disk quotas, single-use enrollment tokens, and multi-table ownership (`Organization -> Lab -> Device -> Container` and `Lab -> Reservation`). Relational foreign keys, ACID transactions, and composite JPQL joins (such as isolating Lab Faculty containers cleanly) guarantee consistency under concurrent student requests.

### Q6. Why have two different ways to access container ports (`cloudflared` URLs vs `cc_tunnel_<port>.py`)?
- **Why Both Are Needed:** Free unauthenticated **Cloudflare Quick Tunnels (`*.trycloudflare.com`)** operate as HTTP/WebSocket reverse proxies—perfect for React, Node.js, Nginx, Python HTTP, or web dashboards directly in any browser. However, databases like **PostgreSQL (`5432`)**, **MySQL**, or **SSH** use raw binary TCP wire protocols rather than HTTP, so CampusCompute encapsulates their raw TCP bytes cleanly inside authenticated WebSocket frames (`/ws/tunnel/{id}/{port}`).

---

## Part 2: Database Schema & Relationship Defense

If an examiner asks you to explain the data model conceptually from your Class/ER diagram:

1. **Multi-Tenancy Root (`Organization`):** Every `User`, `Lab`, `Device`, and `EnrollmentToken` belongs to one `Organization`, ensuring complete isolation between institutions and holding student default quotas (max containers, max CPU cores, max RAM).
2. **Users & Four Roles (`User`):** Stores credentials (BCrypt hash), `mustChangePassword` flag (enforced after bulk CSV onboarding), and role (`ROOT`, `ORG_ADMIN`, `FACULTY`, `STUDENT`).
3. **Laboratories (`Lab`):** Holds building/room details, `isActive` flag, and a **nullable foreign key (`faculty_id`)** referencing a `FACULTY` user. When `faculty_id` is empty (`null`), the lab renders `CLOSED (No Faculty)` and its machines accept zero workloads.
4. **Compute Nodes (`Device`):** Stores hardware inventory, real-time telemetry (`cpuLoadPercent`, `agentVersion`, `dockerVersion`), persistent `deviceSecret` (from token exchange), `ONLINE`/`OFFLINE` state, and an **optional `lab_id`**. Unassigned devices (`lab == null`) operate 24/7; assigned devices obey their lab's supervision and bookings.
5. **Workloads (`Container`):** Links both owner `User` and host `Device`, tracks the 8 AWS-style states (`PENDING` through `DELETED`), allocated specs, `expiresAt` timestamp, exposed ports CSV, dynamic host loopback mappings, and Cloudflare URLs.
6. **Class Bookings (`Reservation`):** Links directly to **`Lab`** (plus `createdBy` for audit) and stores `startTime`, `endTime`, `recurring` boolean, `dayOfWeek`, and browser **`timeZone` (IANA ZoneId)**.
   - *Key Viva Point:* Because schedules are attached to **`Lab`**, transferring lab supervision from one faculty member to another preserves all existing class timetables automatically.
7. **Startup Schema Constraint Sync:** Because Neon PostgreSQL already has existing `CHECK` constraints across production deployments, adding new enum values (like `FACULTY`) won't automatically update existing SQL `CHECK` clauses through Hibernate alone. `SchemaConstraintInitializer` inspects `pg_constraint` on every application startup and keeps enum checks synchronized automatically.

---

## Part 3: Scheduling & Availability Deep-Dive Questions

### Q7. How does the Scheduler pick a machine, and why those specific weights?
After filtering out offline machines, unsupervised/closed labs, hardware-insufficient PCs, and any lab whose timetable overlaps `[now, now + requestedDuration]`, the adaptive strategy scores every valid host:
- **CPU Availability (30%) & RAM Availability (30%):** Prioritizes nodes with the highest headroom first.
- **Load Balance (20%):** Spreads containers evenly rather than packing everything onto one workstation.
- **Reservation Proximity (15%):** Prefers standalone or wider-gap labs whose next class booking is furthest away.
- **Reliability (5%):** Breaks ties in favor of machines with steady uptime.

### Q8. Why did you add Duration (`lifetimeMs`) to Container Creation instead of letting containers run indefinitely?
Without knowing how long a student needs a container, a scheduler only knows whether a lab is free *right now* at `17:45`—allowing a student to spin up an app right before an `18:00` Placement Online Assessment. Adding explicit duration (`30m`–`24h` or custom) lets the backend reject conflicting launches upfront across the **entire requested interval**, persist `expiresAt`, and stop expired containers automatically via the 5-minute TTL reaper.

### Q9. What if a student stops a container during open hours and tries to Restart it later during a booked class?
When a container stops, its host resources are freed. Calling **Restart** executes a **Restart Lab Guard** that re-verifies in real time whether the node's lab is active, still has an assigned faculty member, and has no active booking overlapping the present window—blocking unauthorized restarts during live classes.

### Q10. Why did Render bookings have a 5.5-hour offset bug earlier, and how did you fix it?
Cloud servers on Render execute in UTC, while campus classes follow **IST (`Asia/Kolkata`)**. Weekly recurring slots evaluated using server default time drifted by 5 hours 30 minutes. Recording each faculty member's browser **IANA timezone string** directly inside every `Reservation` and evaluating weekday hours inside `ZoneId` resolved the drift permanently across any cloud region.

### Q11. How does the Availability Explorer predict when a busy node will become free?
Instead of polling nodes continuously, `AvailabilityService` runs a 48-hour **sweep-line simulation** merging all upcoming lab reservations (when capacity pauses/resumes) with all running containers' **`expiresAt`** timestamps (when occupied cores/RAM will reclaim). This lets it compute both the **Duration Matrix** (`30m` to `24h` capability right now) and the **Earliest Feasible Window** for any custom resource query.

---

## Part 4: "What If..." Edge, Failure & Security Questions

### Q12. What if a malicious student runs a fork bomb, fills the disk, or tries accessing `C:\` on the lab PC?
- Containers run unprivileged with **`cap-drop=ALL`** and **`no-new-privileges`**.
- Docker **cgroups** enforce strict hard limits on CPU cores, memory, and process/PID counts, while `/tmp` uses bounded `tmpfs`.
- Zero host drives or institutional folders are mounted inside containers, and ports bind strictly to **`127.0.0.1`**, preventing campus LAN probing.

### Q13. What if Docker Desktop wasn't running because nobody logged into the Windows lab PC after a power cut?
Background Windows Services execute in **Session 0** prior to user desktop login, whereas Docker Desktop normally waits for interactive UI login. Our installer creates an elevated Windows Scheduled Task (`CampusComputeStartDocker`) permitted to execute even **on battery power**. Whenever the agent boots without an active Docker daemon, it triggers this task cleanly so labs recover autonomously after power outages.

### Q14. What if an admin installs CampusCompute on a fresh PC, Docker takes 15 minutes to download, and the 10-minute enrollment token expires?
This actually occurred in early testing and led to our **Two-Step Onboarding Architecture**:
- **Step 1** downloads and configures WSL2, Docker, and the background Windows Service *without* asking for any token.
- **Step 2** triggers only after Docker is ready, asking the admin for a fresh 10-minute single-use token which immediately exchanges for a permanent **`deviceSecret`**.

### Q15. What if a lab PC loses power, loses Wi-Fi, or crashes while containers are running?
- Every **30 seconds**, the agent sends a heartbeat carrying the live list of running Docker IDs (`docker ps`). If a container died internally, the database marks it `STOPPED` cleanly and releases quota/resources on the next heartbeat.
- If the whole machine disconnects, the backend's **90-second heartbeat monitor** marks the node `OFFLINE` so no new student workloads are routed to it.

### Q16. How are brute-force attacks and shared student/faculty logins protected?
- `/api/auth/login` enforces a sliding-window rate limiter allowing **5 attempts per minute per IP** (returning HTTP `429`).
- CSV-imported accounts receive one-time temporary passwords and trigger mandatory password rotation (`mustChangePassword`) upon initial sign-in.
- All WebSocket terminal and TCP tunnel handshakes re-validate JWT signatures and container ownership (`student` owner, `faculty` supervising that node's lab, or `org_admin`).

### Q17. Why can Lab Faculty not see containers running on standalone nodes (`TSK`) or other labs?
Faculty authority is intentionally **lab-scoped**: database queries join `Container -> Device -> Lab` against `lab.faculty.id`. Faculty can monitor, stop, or delete student containers running inside *their own supervised classrooms* without cross-department snooping.

---

## Part 5: Testing Proof, Honest Limitations & Future Roadmap

### How You Tested the System (Exact Verified Facts)
- **Automated Verification (`26` unit tests + build):**
  - **20 Backend JUnit 5 + Mockito tests:** `AdaptiveSchedulerStrategyTest` (5), `LabAndFacultyManagementTest` (7), `AuthRateLimiterAndAccessTest` (3), and `QuotaServiceTest` (5).
  - **6 Agent Python `unittest` tests:** `test_agent_core.py` verifying credential persistence, Docker security constraints, and tunnel lifecycle.
  - **Frontend Vite Production Build:** Verified clean bundling across Student, Faculty, and Admin portals.
- **Live Physical Multi-Node Testing:**
  - Verified live on real Windows hardware (`LAPTOP-IQ7I38PQ`, `DESKTOP-VAQKV4S`, standalone `TSK`), proving closed-lab blocking (`SOCS LAB 2` without faculty), active class overlap rejection (`Placement OA` at 18:00 IST), duration-aware rejection messages, and faculty-scoped container termination.

### Honest Limitations & Planned Next Steps (Never Hide Limitations in Viva)
1. **Ephemeral Container Filesystems:** Work inside containers stays on local Docker overlays; if a container expires beyond its duration and is cleaned up, unsaved workspace data does not automatically sync across hosts yet (*Future: NFS / institutional MinIO persistent volumes*).
2. **CPU/RAM Compute Only:** Current scheduling governs CPU, RAM, and disk; discrete GPU VRAM allocation is not yet exposed (*Future: `nvidia-smi` GPU telemetry & CUDA tiering*).
3. **Single-Node Affinity (No Live Container Migration):** A container stays bound to its launch host until stopped/deleted; if a faculty class starts unexpectedly *earlier* than an already-running student container's end time, graceful live checkpoint/migration across hosts is not automatic (*Future: CRIU checkpointing & 10-minute WebSocket pre-emption warnings*).

---

## Part 6: UPES End-Term Rubric Defense (Core Computational Skills & Test Cases)

The UPES End-Term evaluation awards **50 Marks** across Theoretical Knowledge (`5`), Computational Knowledge (`5`), Test Case & Deployment (`10`), Soft Skills (`10`), Report (`5`), and an unmoderated **Core Computational Skills (`15 Marks`)** block required for an **O grade**. Use the mapping below when evaluators ask how core CS fundamentals operate inside the implemented codebase.

### Core Computational Skills (15 Marks) Mapped to Codebase Primitives
- **Operating Systems & Kernel Isolation:**
  - Container sandboxing uses Linux kernel **cgroups** (`cpu_quota`, `mem_limit`, `pids_limit`) and **namespaces** with dropped capabilities (`--cap-drop=ALL`) and `no-new-privileges`, preventing fork bombs or host privilege escalation.
  - On Windows lab nodes, background agents run inside **Session 0** (non-interactive NSSM service before user login). To prevent Docker Desktop stalling on Session 0 or battery power, onboarding creates a SYSTEM-level Scheduled Task (`CampusComputeStartDocker`) with battery execution permitted and communicates over the local Named Pipe (`npipe:////./pipe/docker_engine`).
- **Computer Networks, OSI Layers & IPC:**
  - Campus PCs sit behind institutional NAT routers without static IPs; the Python agent initiates an outbound TLS Layer-7 **WebSocket (`WSS` on TCP Port `443`)** connection (`/ws/agent`).
  - Browser terminals multiplex **PTY** I/O streams over `/ws/terminal/{containerId}`, HTTP services use ephemeral **Cloudflare Quick Tunnels** (`cloudflared` loopback proxies to `127.0.0.1`), and binary TCP protocols (PostgreSQL `5432`) multiplex base64 frames (`TUNNEL_OPEN`, `TUNNEL_DATA`, `TUNNEL_CLOSE`) over `/ws/tunnel/{containerId}/{port}`.
- **DBMS, Relational Integrity & Query Optimization:**
  - Neon PostgreSQL stores multi-tenant entities with `Long` primary keys and nullable foreign keys (`Lab.faculty` nullable for `CLOSED` labs; `Device.lab` nullable for 24/7 standalone pool nodes), backed by **HikariCP** connection pooling.
  - Lab Faculty container queries (`findByDeviceLabFacultyIdWithDetails`) use eager **`LEFT JOIN FETCH`** chains across `Device`, `Lab`, `Faculty`, `User`, and `Organization` to eliminate Hibernate N+1 queries and lazy proxy serialization errors.
  - Startup bean `SchemaConstraintInitializer` inspects `pg_constraint` metadata on boot and idempotently synchronizes enum `CHECK` constraints across rolling cloud deployments.
- **Concurrency, Scheduling Algorithms & Complexity:**
  - **Adaptive Placement (`AdaptiveSchedulerStrategy`):** Combines hard governance stream filters (offline, closed/no-faculty lab, full `[now, now + lifetimeMs]` overlap in IANA `ZoneId`) with a 5-factor weighted score (`0.30 CPU + 0.30 RAM + 0.20 Load + 0.15 ReservationProximity + 0.05 Reliability`) and throws diagnostic `NoDeviceAvailableException` on miss.
  - **48h Sweep-Line Solver (`AvailabilityService`):** Sorts booking and `expiresAt` boundary events in `O(E log E)` time (`< 5 ms` per org) and walks contiguous `FREE` segments (`findFeasibleSlots`) to populate Duration Matrices (`30m`–`24h`).
  - **Thread Safety & Asynchronous I/O:** Spring `@Scheduled` background threads sweep expired TTL containers every `5 minutes` (`300000 ms`) and stale `90-second` node heartbeats; brute-force defense uses a sliding-window IP rate limiter (`5 attempts/min -> HTTP 429`); the Python edge agent runs non-blocking `asyncio` coroutines for concurrent heartbeats, PTY shells, and `cloudflared` subprocesses.

### Success vs. Failure Test Cases for Evaluator Defense (10 Marks)
| Category | Test Scenario Executed | Expected & Observed Outcome |
| :--- | :--- | :--- |
| **Success Case** | Launch 25-min container in `SOCS LAB` finishing before 18:00 IST class | Placed on highest-scoring PC with exact pre-class `expiresAt` (`PASSED`). |
| **Failure / Conflict** | Launch 1-hr container at 17:30 IST overlapping 18:00 "Placement OA" booking | Rejected deterministically by `SchedulerService`; Restart Guard also blocks stopped container restarts (`PASSED`). |
| **Failure / Closed Lab** | Attempt container launch or restart on host inside faculty-less `SOCS LAB 2` | Blocked with explicit `CLOSED (No Faculty)` reason while standalone `TSK` stays open (`PASSED`). |
| **RBAC / Scope Check** | Lab Faculty opens `/faculty/containers` across `SOCS LAB` + standalone `TSK` | Displays and permits Stop/Delete strictly for `SOCS LAB` containers; zero access to `TSK` (`PASSED`). |
| **Security Throttle** | Submit 6 invalid login attempts within 60 seconds from one IP | First 5 return `HTTP 401`; 6th returns `HTTP 429` (`AuthRateLimiterAndAccessTest`, `PASSED`). |
| **OTA & Resilience** | Simulate agent update zip via GitHub Release & kill Docker container directly | `updater.py` validates via `compileall`, keeps `config.yaml`/containers, restarts cleanly; next 30s `docker ps` heartbeat syncs DB (`PASSED`). |
