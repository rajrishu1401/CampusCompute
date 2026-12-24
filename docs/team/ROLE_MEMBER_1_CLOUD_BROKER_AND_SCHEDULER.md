# Member 1 (Cloud A) — Cloud Broker & Scheduler Study & Viva Guide

**Primary Role:** Cloud Broker & Scheduler  
**Main Ownership:** Backend Control Plane Logic, Resource Allocation, Adaptive Duration-Aware Scheduling, Availability Engine, Timetable Governance & Database Modeling

---

## 1. Your 30-Second Viva Pitch

> "I engineered the centralized Spring Boot Control Plane that acts as the brain of CampusCompute. My module decides *which* lab computer should host a student's container using a weighted 5-factor adaptive scoring algorithm, prevents conflicts with faculty class timetables across the container's entire requested duration in local campus timezones, computes 48-hour sweep-line availability timelines so students never launch blindly, and automatically reclaims resources when containers expire."

---

## 2. Core Engineering Concepts You Must Master

### A. Inversion of Control & Dependency Injection (Spring Boot 3.2 / Java 17)
- Instead of tightly coupling controllers, services, and database queries together, the backend separates HTTP/WebSocket entry points (**Controllers & Handlers**), business rules (**Services**), and SQL persistence (**JPA Repositories**).
- Spring injects dependencies cleanly, making core algorithms directly unit-testable with Mockito without spinning up PostgreSQL.

### B. Relational Domain Modeling & ACID Resource Accounting (PostgreSQL + JPA/Hibernate)
You must be able to draw and explain how all seven entities connect:
- **Organization:** Top-level tenant root holding institutional student quotas (max containers, max CPU cores, max RAM).
- **User:** Supports four distinct roles (`ROOT`, `ORG_ADMIN`, `FACULTY`, `STUDENT`), BCrypt password hashes, and `mustChangePassword` enforcement.
- **Lab:** Represents a physical room (e.g., `SOCS LAB`), with a **nullable `faculty` foreign key**. Why nullable? Because a lab can be created before assigning a supervisor, but remains `CLOSED (No Faculty)` so no workloads run on unsupervised lab machines.
- **Device:** Represents a lab computer (`usedCpuCores`, `usedRamBytes`, `usedDiskBytes`, `cpuLoadPercent`, optional `lab` link, persistent `deviceSecret`). Standalone devices (`lab == null`) stay pooled 24/7.
- **Container:** Tracks owner, assigned host device, 8 lifecycle states, allocated CPU/RAM/disk, dynamic port maps, service URLs, and **`expiresAt`** lifetime deadline.
- **Reservation:** Links to **`Lab`** (not directly to the faculty login!) with `startTime`, `endTime`, `recurring` weekly flags, `dayOfWeek`, and browser **IANA `timeZone`** (`Asia/Kolkata`).
- **EnrollmentToken:** 10-minute single-use token consumed during node onboarding.

### C. Hard Governance Gates Before Scheduling
Before any weighted scoring runs, `SchedulerService` runs strict exclusion rules so convenience never overrides classroom operations:
1. Device must be **`ONLINE`** with an active outbound `/ws/agent` WebSocket session.
2. If assigned to a lab, that lab must be **active** AND have a **faculty supervisor assigned** (`faculty != null`).
3. **Full-Duration Timetable Check:** Using the student's requested duration (`lifetimeMs`), the backend checks `[now, now + lifetimeMs]` against both one-time UTC reservations and recurring weekly bookings evaluated inside each reservation's IANA `ZoneId`.
4. Free CPU, RAM, and Disk on the device must all satisfy the student's request.

### D. The 5-Factor Adaptive Scoring Algorithm (`AdaptiveSchedulerStrategy`)
Once candidates pass the hard gates, each valid node receives a weighted score:
- **CPU Availability (30%):** Free CPU cores / total CPU cores.
- **RAM Availability (30%):** Free RAM / total RAM.
- **Load Balance (20%):** Inversely scales with running container count on that node so work spreads fairly.
- **Reservation Proximity (15%):** Rewards machines with the longest uninterrupted idle window before the lab's next booked class.
- **Reliability Score (5%):** Favors stable machines with strong uptime history.

### E. Diagnostic Root-Cause Reporting (`NoDeviceAvailableException`)
If zero devices qualify, the scheduler inspects why candidates failed and tells the student the exact cause instead of a generic error—distinguishing between **all nodes offline**, **labs closed without faculty**, **lab booked / lifetime overlaps a class window**, or **requested CPU/RAM exceeding every node's hardware limit**.

### F. Restart Timetable Guard & 5-Minute TTL Expiration Reaper
- **Restart Guard:** Stopping a container frees its reserved CPU/RAM. Before allowing a stopped container to restart, the backend re-verifies that its host lab is active, still has a faculty supervisor, and is not currently inside a class booking window.
- **Expiration Reaper:** A background scheduled job runs every **5 minutes**, finds `RUNNING` containers past their `expiresAt` timestamp, and issues stop commands automatically so idle containers never leak into upcoming classes.

### G. 48-Hour Sweep-Line Availability Engine (`AvailabilityService`)
- Instead of maintaining a separate microservice or guessing open times, the backend runs an in-memory **event-sweep algorithm** over the next 48 hours (`O(N log N)` per device, `<5 ms` total):
  - Collects lab reservation intervals (when hardware locks and unlocks) and active container `expiresAt` events (when currently occupied CPU/RAM will become free again).
  - Outputs the **Duration Matrix** (`30m` to `24h` max achievable CPU/RAM/Disk right now) and solves the **Earliest Window Feasibility Finder** for custom user queries.

### H. Non-Destructive Lab Transfers & Startup Enum Sync
- **Lab Ownership Transfers:** Because schedules attach to `Lab` rather than the previous faculty account, reassigning or removing a faculty member preserves every scheduled class untouched.
- **Startup Constraint Sync (`SchemaConstraintInitializer`):** Hibernate `ddl-auto: update` adds columns automatically but does not alter existing PostgreSQL `CHECK` constraints when new roles (`FACULTY`) are added. Our startup runner queries `pg_constraint` metadata on boot and updates enum constraints safely.

---

## 3. Member 1 Viva Questions & Model Answers

1. **Q: Why did you link `Reservation` to `Lab` instead of the Faculty user?**  
   **A:** A physical classroom's timetable belongs to the room, not the person currently supervising it. When an admin transfers `SOCS LAB` from one faculty member to another or temporarily unassigns them, tying schedules to `Lab` ensures zero class bookings are lost.

2. **Q: Why did you add a `Required Duration` parameter instead of just checking if a lab is free right now?**  
   **A:** Checking only the current instant lets a student launch a 2-hour container at 17:50 right before an 18:00 exam. Checking `[now, now + lifetimeMs]` prevents overlaps across the container's entire lifetime and enables automatic TTL cleanup via `expiresAt`.

3. **Q: How did you handle timezone differences between Render cloud servers and campus classrooms?**  
   **A:** Cloud JVMs run in UTC. We store the browser's exact IANA timezone ID (like `Asia/Kolkata`) on each reservation so recurring weekday schedules always evaluate against local campus clock hours regardless of where the backend is deployed.

4. **Q: Why didn't you deploy `AvailabilityService` as a separate microservice?**  
   **A:** The sweep-line solver depends directly on real-time in-memory WebSocket connectivity and PostgreSQL device/container/reservation state. Keeping it inside the modular Spring Boot control plane avoids network hops, extra cloud costs, and distributed sync lag while executing in under 5 ms.

5. **Q: How does your system prevent duplicate allocation if two students click Launch at the exact same millisecond?**  
   **A:** Allocation runs inside Spring transactional boundaries backed by PostgreSQL ACID consistency, updating `usedCpuCores`, `usedRamBytes`, and `usedDiskBytes` atomically alongside container creation.

6. **Q: Why can't a device inside an unassigned/faculty-less lab be used, while a completely unassigned standalone PC (`TSK`) can?**  
   **A:** A lab created without a faculty supervisor (`SOCS LAB 2`) represents an unmanaged classroom with no instructor governing its timetable, so it stays safely `CLOSED`. A standalone node (`lab == null`) is explicitly a dedicated compute resource outside teaching rooms and operates 24/7.

7. **Q: What happens when a student tries to restart an old stopped container during class hours?**  
   **A:** The Restart Guard re-validates lab status (`isActive`, `faculty != null`) and active class bookings before forwarding `RESTART_CONTAINER` to the agent, blocking it cleanly if the room is booked or closed.

8. **Q: What unit tests prove your scheduling and quota logic work?**  
   **A:** Our Maven test suite runs **20 JUnit 5 + Mockito unit tests** across `AdaptiveSchedulerStrategyTest` (5 tests), `LabAndFacultyManagementTest` (7 tests), `AuthRateLimiterAndAccessTest` (3 tests), and `QuotaServiceTest` (5 tests), all verified passing.
