# 05 — Scheduling, Availability Engine, Governance & Security

CampusCompute's distinguishing engineering contribution is balancing **frictionless student cloud self-service** with **strict academic classroom integrity**. Student containers must never degrade or overlap live instructional sessions.

---

## Part 1: Lab Governance & Timetable Ownership

Every physical compute device registered in an institutional organization falls into one of three governance states:

1. **Standalone Compute Node (`lab == null`):** Not inside any teaching classroom (for example dedicated server/edge desktops like `TSK`). Remains pooled **24/7** without class timetable locks.
2. **Open Supervised Lab (`lab != null`, `isActive == true`, `faculty != null`):** A computer lab (such as `SOCS LAB`) actively managed by an assigned Lab Faculty member. Students can pool idle compute on its PCs *except* during that lab's booked academic timetable slots.
3. **Closed / Unsupervised Lab (`faculty == null` or `isActive == false`):** Labs created without an assigned Lab Faculty member (for example `SOCS LAB 2`) are visibly badged **`CLOSED (No Faculty)`**. Every machine attached to a closed lab is strictly isolated from new container launches and container restarts so unmanaged rooms cannot silently run workloads.

### Non-Destructive Ownership Transfers
When an Organization Admin reassigns a laboratory from Faculty A to Faculty B (or temporarily unassigns a faculty member):
- A confirmation dialog warns that supervision is transferring.
- **All existing timetable reservations stay intact** on the `Lab` entity rather than belonging to the previous instructor's login account, ensuring classes are never accidentally wiped out during staffing changes.

### Solving Cloud Timezone Drift (IANA `ZoneId`)
Cloud servers running Spring Boot (such as Render) operate in UTC by default. A naive recurring class scheduled for "Monday 18:00" would drift by 5 hours 30 minutes relative to UPES Dehradun (`Asia/Kolkata`).
- Whenever a Lab Faculty member creates a one-time or weekly recurring booking in the browser, the frontend attaches the user's exact browser **IANA timezone string** (e.g., `Asia/Kolkata`) alongside the schedule.
- The backend `ReservationService` evaluates all recurring weekday time windows strictly inside each reservation's persisted `ZoneId`, guaranteeing millisecond-accurate blocking regardless of where the backend server is hosted.

---

## Part 2: Adaptive Duration-Aware Scheduling Algorithm

When a student submits a launch request specifying CPU cores, RAM, disk, and **Required Duration** (`lifetimeMs`, from 5 minutes up to 7 days with presets like 30m, 1h, 2h, 4h, 8h, 12h, 24h), `SchedulerService` executes a two-phase placement pipeline:

### Phase A: Hard Governance, Duration & Capacity Filters
Candidate devices inside the student's organization are excluded immediately unless every condition holds:
1. Device status is `ONLINE` and holds an active `/ws/agent` WebSocket connection.
2. If assigned to a Lab, that Lab is **active** and has an **assigned Lab Faculty** member.
3. Evaluating the full requested interval from **now through `now + lifetimeMs`** finds zero overlapping one-time or recurring reservations on that node's lab.
4. Free CPU cores, free RAM bytes, and free disk bytes are all greater than or equal to the student's requested resources.

### Phase B: Weighted 5-Factor Adaptive Scoring
Among all surviving eligible hosts, the adaptive strategy computes a composite score in `[0.0, 1.0]` and selects the highest-scoring device:

- **CPU Availability (`30%`):** Ratio of unallocated CPU cores to total host CPU cores.
- **RAM Availability (`30%`):** Ratio of unallocated RAM to total host RAM.
- **Load Balance (`20%`):** Favors nodes running fewer active containers to spread hardware wear and network I/O.
- **Reservation Proximity (`15%`):** Measures how far into the future the host lab's next scheduled class lies, prioritizing labs with wider uninterrupted idle windows.
- **Historical Reliability (`5%`):** Favors nodes with clean uptime records and fewer heartbeat dropouts.

### Diagnostic Root-Cause Failure Messages
If zero devices qualify, CampusCompute never shows a generic "Something went wrong" failure. Instead, `NoDeviceAvailableException` aggregates why candidate devices were eliminated and pinpoints the exact bottleneck to the student:
- Whether all nodes in the institution are currently offline;
- Whether labs are closed awaiting faculty assignment;
- Whether nodes had sufficient hardware but are **booked** (or would be interrupted before the requested duration finishes, showing the blocking class time); or
- Whether requested CPU/RAM/Disk exceeds the maximum free capacity on any available machine.

### Restart Timetable Guard
Stopping a container releases its CPU/RAM accounting back to the host. When a student later tries to **Restart** a stopped container, `ContainerService` runs the **Restart Guard**: if that node's lab was since marked closed, lost its faculty supervisor, or entered an active booked class window, the restart is blocked cleanly with a clear explanation rather than waking up during a live class.

---

## Part 3: 48-Hour Sweep-Line Availability Engine

Students used to face trial-and-error guesswork when choosing how long to request a container or how many cores were free before an evening lab. CampusCompute's **Resource & Time Availability Engine** eliminates guesswork by running an in-memory **48-hour sweep-line simulation** directly inside the Spring Boot backend (executing in under 5 ms with zero external microservice overhead):

1. **Data Collection:** Combines online device metrics, every device's lab booking intervals over the next 48 hours, and currently running containers' `expiresAt` reclamation timestamps.
2. **Node State Classification:** Groups each node into `Available Unlimited`, `Available Until Next Class (From -> To)`, `Booked Now (Until)`, `Closed (No Faculty / Inactive)`, or `Offline`.
3. **Duration Matrix Calculation:** Pre-calculates the maximum schedulable CPU cores, RAM, Disk, and eligible node count across standard lifetimes (**30 minutes, 1 hour, 2 hours, 4 hours, 8 hours, 12 hours, 24 hours**) so students see what is achievable right now and can launch with one click.
4. **Earliest Window Feasibility Finder:** Given any custom target requirement `(CPU, RAM, Disk, Duration)`, the sweep-line merges reservation endpoints and scheduled container expirations to pinpoint the **earliest feasible open launch window**—either immediately available now, or the exact timestamp in the next 48 hours when capacity frees up.

---

## Part 4: Multi-Layer Security & Container Lifecycle Reaper

| Security / Governance Layer | Mechanism Implemented |
| :--- | :--- |
| **Brute-Force Defense** | Sliding-window login rate limiter allowing at most **5 login attempts per minute per IP**, returning HTTP `429 Too Many Requests` on excess. |
| **Account Hygiene** | Bulk-imported faculty and student accounts receive temporary passwords paired with mandatory password-change enforcement on first login. |
| **Role-Based Access Control (RBAC)** | Strict server-side authorization dividing permissions across `ROOT`, `ORG_ADMIN`, `FACULTY`, and `STUDENT`, plus org-boundary isolation. |
| **HTTP Security Headers** | Responses enforce `Content-Security-Policy (CSP)`, `X-Frame-Options: SAMEORIGIN`, and `X-Content-Type-Options: nosniff`. |
| **Lab-Scoped Faculty Visibility** | Faculty container APIs filter strictly through a database join from `Container -> Device -> Lab` checking the requesting faculty's ID. |
| **5-Minute TTL Expiration Reaper** | A scheduled Spring Boot background sweep checks every 5 minutes for containers past `expiresAt`, automatically issuing stop commands so forgotten containers never linger into upcoming class slots or hoard student quotas. |
