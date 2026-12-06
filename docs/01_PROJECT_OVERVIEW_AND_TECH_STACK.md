# 01 — Project Overview & Complete Tech Stack

## What Is CampusCompute?

**CampusCompute** is a multi-tenant **Private Academic Cloud Platform** designed for universities and engineering institutions. Its core purpose is to harvest the massive amount of idle CPU, RAM, and disk power sitting unused inside physical computer laboratories during evenings, nights, weekends, and unscheduled gaps between classes—and turn that hardware into an AWS-like self-service Docker container cloud for students.

### The Core Problem It Solves

1. **Underutilized Institutional Hardware:** Universities maintain hundreds or thousands of high-specification lab computers (typically 8–16 cores and 16–64 GB RAM). Yet scheduled classes usually occupy labs only 6–8 hours on weekdays, leaving 60–75% of weekly compute capacity sitting idle.
2. **High Public Cloud Expenses for Students:** Students studying backend engineering, cloud computing, databases, or distributed systems run out of free-tier credits quickly and often pay out of pocket (or cannot access credit cards) to test Linux servers, web apps, and databases.
3. **Classroom Disruption Risks of Ad-Hoc Tools:** Simply letting students SSH into lab machines breaks coursework setups, consumes lab PC resources during live exams or classes, and leaves security holes across university networks.

### How CampusCompute Solves It

Instead of installing heavy Virtual Desktop Infrastructure (VDI) or wiping lab Windows installations to build dedicated Kubernetes server racks, CampusCompute installs a lightweight, non-intrusive background service (**Compute Agent**) directly onto existing Windows or Linux lab desktops alongside regular academic software.

- **Students** get an instant, browser-based portal to launch isolated Linux, web, or database containers for chosen durations, interact through an in-browser terminal, and generate live public HTTPS URLs or database bridges—at zero personal cost.
- **Lab Faculty** retain strict authority over their assigned computer labs: they can book one-time exams or weekly recurring classes, see whether their labs are currently pooled or blocked, and inspect or terminate student containers executing on their lab machines.
- **Organization Administrators** onboard machines in minutes using temporary tokens, organize devices into laboratories, transfer lab supervision between faculty members, upload faculty and student cohorts via CSV, monitor utilization, and set student resource quotas.

---

## Complete Technology Stack

CampusCompute uses a modern, decoupled distributed stack chosen for cross-platform compatibility, strong type safety, low cloud operating cost, and real-time bidirectional networking.

### 1. Frontend Layer (Client Web Application)
| Technology | Role in CampusCompute | Why It Was Chosen |
| :--- | :--- | :--- |
| **React 18** | Core UI library for single-page application | Component-driven architecture cleanly separates Student, Faculty, Admin, and Root dashboards. |
| **Material UI (MUI v5)** | UI design system, tables, dialogs, chips, tabs | Delivers clean enterprise data tables, Gantt availability timelines, status badges, and responsive dialogs consistently. |
| **Redux Toolkit** | Client-side state management | Maintains authenticated user sessions, role identity, and shared portal state reliably. |
| **Vite** | Build tool and asset bundler | Near-instant developer builds and heavily optimized static production bundles. |
| **Axios** | HTTP client for REST communication | Automatic JWT bearer token injection and centralized handling of 401/403/429 error diagnostics. |
| **xterm.js** | In-browser PTY terminal emulator | Renders full interactive bash/sh terminal sessions directly over WebSockets with copy/paste and resize support. |

### 2. Backend Control Plane (Orchestration Server)
| Technology | Role in CampusCompute | Why It Was Chosen |
| :--- | :--- | :--- |
| **Java 17** | Runtime language for the control plane | Strong static typing, LTS stability, clean concurrency primitives, and mature JVM performance. |
| **Spring Boot 3.2** | REST API, WebSocket broker, scheduler, DI | Unifies HTTP APIs, WebSocket endpoints, scheduled background jobs, and JPA persistence in one deployable unit. |
| **Spring Security + JJWT** | Authentication, JWT signing, RBAC | Enforces stateless HMAC-SHA256 tokens, password hashing (BCrypt), security headers, and strict endpoint role isolation. |
| **Spring Data JPA / Hibernate** | Object-relational mapping and queries | Clean entity modeling across Organizations, Labs, Devices, Containers, and Reservations with JPQL isolation queries. |
| **Spring WebSocket** | Persistent agent, terminal, and tunnel links | Drives real-time full-duplex messaging between browsers, control plane, and behind-NAT campus agents. |
| **Maven + JUnit 5 + Mockito** | Build lifecycle and automated verification | Guarantees deterministic unit verification for scheduling weights, lab ownership transfers, quotas, and rate limiting. |

### 3. Persistence Layer (Database)
| Technology | Role in CampusCompute | Why It Was Chosen |
| :--- | :--- | :--- |
| **PostgreSQL 15+ (Neon)** | Primary relational source of truth | Strong ACID transactional safety for resource accounting, `Long` (`BIGINT`) relational primary keys, and time-zone aware reservations. |
| **HikariCP** | High-throughput JDBC connection pooling | Minimizes cloud database handshake latency during parallel student requests and agent heartbeats. |

### 4. Campus Edge Compute Agent & Windows Installer
| Technology | Role in CampusCompute | Why It Was Chosen |
| :--- | :--- | :--- |
| **Python 3.11+** | Agent daemon runtime | Rich systems/process ecosystem, rapid cross-platform OS control across Windows and Linux, and lightweight footprint. |
| **docker-py (Docker SDK)** | Local container orchestration | Controls image pulls, cgroup CPU/RAM caps, capability dropping, dynamic port publishing, and PTY exec streams cleanly. |
| **websockets / asyncio** | Outbound control-plane transport | Maintains a resilient persistent encrypted tunnel back to Render, multiplexed alongside terminal and TCP tunnel traffic. |
| **psutil** | Hardware and OS telemetry | Samples physical CPU cores, load percentage, RAM usage, and disk availability accurately every 30 seconds. |
| **Docker Desktop / WSL2 (Win) / Docker Engine (Linux)** | Container isolation runtime | Enforces kernel-level namespaces and hard resource ceilings so student workloads cannot crash the lab PC. |
| **Cloudflare Tunnel (`cloudflared`)** | Ephemeral public HTTPS reverse proxy | Gives HTTP/Web containers instant public HTTPS URLs (`*.trycloudflare.com`) with zero router configuration. |
| **PyInstaller + Tkinter + NSSM + Windows Scheduled Tasks** | Standalone `.exe` installer and service daemon | Bundles Python dependencies into one executable, registers a native Windows background service, and solves Session-0 Docker daemon startup. |

---

## Architectural Design Philosophy

- **Zero Inbound Ports on Campus:** Agents dial **out** to the cloud control plane over standard HTTPS/WSS (`443`). Campus IT teams never have to configure NAT rules, VPNs, or public IP addresses for individual lab PCs.
- **No Redundant Microservice Sprawl:** Complex capabilities—such as the 48-hour sweep-line availability engine, adaptive scoring scheduler, WebSocket multiplexers, and expiration reaper—run cleanly inside the unified Spring Boot control plane, sharing transactional memory and relational state with sub-5ms overhead.
- **Non-Disruptive Coexistence:** Installing CampusCompute on a Windows lab workstation never restricts regular classroom logins or desktop tools; academic classes take immediate priority over student containers through automated timetable locks.
