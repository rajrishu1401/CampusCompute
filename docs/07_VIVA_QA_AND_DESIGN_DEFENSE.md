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
