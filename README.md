# CampusCompute — Private Academic Cloud for Utilizing Idle Laboratory Resources

[![React](https://img.shields.io/badge/React-18.x-blue.svg)](https://react.dev/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.0-green.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-15+-336791.svg)](https://www.postgresql.org/)
[![Python](https://img.shields.io/badge/Python-3.11+-yellow.svg)](https://www.python.org/)
[![Docker](https://img.shields.io/badge/Docker-24+-2496ED.svg)](https://www.docker.com/)

**A multi-tenant private Infrastructure-as-a-Service (IaaS) platform that transforms idle university laboratory workstations into timetable-governed Docker compute pools for engineering students.**

---

## Table of Contents

- [Overview](#overview)
- [Key Implemented Features](#key-implemented-features)
- [Core Engineering Innovations](#core-engineering-innovations)
- [Architecture](#architecture)
- [Technology Stack](#technology-stack)
- [Repository Structure](#repository-structure)
- [Documentation and Reports](#documentation-and-reports)
- [Getting Started](#getting-started)
- [Verification and Testing](#verification-and-testing)
- [Academic Context and Team](#academic-context-and-team)

---

## Overview

Higher-education institutions maintain thousands of multi-core workstations inside instructional laboratories that stay idle 60–75% of the week outside scheduled classes (evenings, nights, weekends, and timetable gaps). Meanwhile, engineering students face laptop bottlenecks or recurring public cloud charges when running Dockerized backend services, databases, and Linux sandboxes.

**CampusCompute** eliminates this gap by pooling existing campus PCs into a governed private cloud without purchasing server-rack hardware or interfering with daytime classes:

- **Zero Classroom Disruption:** Laboratories remain locked to faculty timetables in each booking's local IANA timezone (`ZoneId`), while unassigned standalone hosts stay pooled 24/7.
- **Behind-NAT Campus Edge:** Laboratory PCs initiate outbound-only TLS WebSocket (`WSS 443`) sessions to the cloud control plane—no static public IPs or university firewall changes are required.
- **Deterministic Self-Service:** Students preview guaranteed launch slots across the next 48 hours before creating sandboxed containers with instant browser terminals, HTTPS URLs, or TCP database tunnels.

---

## Key Implemented Features

### Student Portal
- **Preset & Custom Container Launcher:** One-click stacks (`Ubuntu`, `Nginx`, `Node.js`, `Python`, `PostgreSQL`) with custom CPU/RAM/Disk, environment variables, exposed ports, and lifetime (`30m` – `24h`).
- **48-Hour Sweep-Line Availability Explorer:** Duration Matrix, per-node Gantt timelines, and Earliest Window Finder showing exact open launch windows before submission.
- **Zero-Config Access:** Integrated browser PTY terminal (`xterm.js` via `/ws/terminal/{id}`), one-click **Cloudflare Quick Tunnel** HTTPS URLs (`*.trycloudflare.com`), and downloadable **TCP-over-WebSocket bridge scripts** (`cc_tunnel_<port>.py`) for database clients like pgAdmin/DBeaver.
- **Personal Quota Enforcement:** Live tracking of active containers, allocated CPU cores, and RAM limits against institutional quotas.

### Lab Faculty Portal
- **Open / Booked Lab Status Cards:** Real-time visibility into assigned labs, connected devices, and upcoming class schedules.
- **Timezone-Accurate Lab Reservations:** Book one-time assessments or weekly recurring classes with automatic browser IANA timezone detection (`Asia/Kolkata`).
- **Lab-Scoped Container Governance:** Inspect, **Stop**, or **Delete** student containers executing strictly on workstations inside laboratories that faculty member supervises.

### Organization Admin & Root Portals
- **Optional-Faculty Lab Management:** Create labs with optional faculty assignment (unassigned labs stay `CLOSED`) and perform confirmation-protected faculty transfers preserving all schedules and devices.
- **Fleet & Cohort Onboarding:** Bulk CSV student/faculty upload with automatic temporary passwords + mandatory first-login password rotation, live CSV cluster metric exports, and 10-minute single-use agent enrollment tokens.
- **Multi-Tenant Root Oversight:** Organization provisioning, global monitoring, and institutional quota governance.

### Compute Edge Agent & Windows Two-Step Installer
- **Hardened Docker Execution:** Runs containers via `docker-py` with `--cap-drop=ALL`, `no-new-privileges`, cgroup CPU/RAM/PID bounds, and loopback-only (`127.0.0.1`) port publishing.
- **Two-Step GUI Installer (`campuscompute_installer.exe`):** Separates slow WSL2/Docker Desktop provisioning (Step 1) from fresh 10-minute token registration (Step 2) so enrollment never expires mid-install.
- **Windows Session-0 Recovery & OTA Updates:** Provisions NSSM service + `CampusComputeStartDocker` Scheduled Task (battery start enabled) and self-updates safely from signed GitHub Release ZIPs while preserving `config.yaml` and active containers.

---

## Core Engineering Innovations

1. **Adaptive 5-Factor Duration-Aware Scheduler (`AdaptiveSchedulerStrategy`):**
   Filters out offline hosts, `CLOSED` labs without assigned faculty, and any device with class reservations overlapping the container's entire `[now, now + lifetimeMs]` window (enforced identically on `Stop -> Restart`), then ranks candidates using weighted scoring:
   - CPU Availability (`0.30`) + RAM Availability (`0.30`) + Load Spread (`0.20`) + Reservation Proximity (`0.15`) + Node Reliability (`0.05`).
2. **48-Hour Sweep-Line Resource & Time Engine (`AvailabilityService`):**
   Merges facility timetables with active container `expiresAt` reclamation timestamps into sorted boundary intervals in `< 5 ms`, computing exact Duration Matrices and earliest feasible future launch slots.
3. **Hybrid Edge Reachability (`TunnelManager` + `/ws/tunnel`):**
   Pairs ephemeral HTTP Cloudflare Quick Tunnels (`cloudflared`) with a base64 TCP-over-WebSocket multiplexer for non-HTTP binary protocols (PostgreSQL, Redis, custom sockets).
4. **Resilient Cloud-to-DB Schema Sync (`SchemaConstraintInitializer`):**
   Synchronizes PostgreSQL `pg_constraint` role/status checks idempotently at boot and enforces sliding-window IP rate limiting (`5 attempts/min -> HTTP 429`).

---

## Architecture

CampusCompute operates across three distributed layers:

```text
+-------------------------------------------------------------------+
|               Presentation Layer (Vercel Edge CDN)                |
|  Student Portal  |  Lab Faculty Portal  |  Org Admin / Root UI    |
|            React 18, Material UI v5, Redux Toolkit, xterm.js      |
+-------------------------------------------------------------------+
                                  |
                        HTTPS REST / WSS (443)
                                  v
+-------------------------------------------------------------------+
|                  Control Plane Layer (Render Cloud)               |
|  Spring Boot 3.2 REST API  |  Adaptive Scheduler & 48h Solver     |
|  JWT RBAC & Rate Limiter   |  WS Multiplexer & 5-Min TTL Reaper   |
+-------------------------------------------------------------------+
         |                                           ^
   TLS PostgreSQL                               Outbound WSS
         v                                    (30s Heartbeat / Cmds)
+-------------------------+         +-------------------------------+
| Neon PostgreSQL 15+     |         | Campus Edge Layer (Lab PCs)   |
| HikariCP Pool + ACID DB |         | Python Agent + Docker Engine  |
| Multi-Tenant Schema     |         | cloudflared Quick Tunnels     |
+-------------------------+         +-------------------------------+
```

For full architectural, class, sequence, deployment, and IPC diagrams, see `reports/diagrams/` and [docs/01_PROJECT_OVERVIEW_AND_TECH_STACK.md](docs/01_PROJECT_OVERVIEW_AND_TECH_STACK.md).

---

## Technology Stack

| Layer | Technologies |
| :--- | :--- |
| **Frontend** | React 18, Vite, Material UI (MUI v5), Redux Toolkit, Axios, xterm.js, Vercel CDN |
| **Backend Control Plane** | Java 17, Spring Boot 3.2.0, Spring Security, JJWT, BCrypt, Spring Data JPA / Hibernate, HikariCP, Spring WebSocket, Render |
| **Database** | Neon Managed PostgreSQL 15+ (TLS) |
| **Compute Edge Agent** | Python 3.11+, `docker-py`, `websockets`, `psutil`, `pyyaml`, PyInstaller, Tkinter, NSSM, Windows Scheduled Tasks |
| **Tunneling & OTA** | Cloudflare Quick Tunnels (`cloudflared`), raw TCP-over-WebSocket bridge, GitHub Releases |

---

## Repository Structure

```text
Major/
├── backend/                    # Spring Boot 3.2 control plane, scheduler, availability solver, WS gateway
├── frontend/                   # React 18 + MUI multi-portal web application (Student, Faculty, Admin, Root)
├── agent/                      # Cross-platform Python edge agent, Docker sandbox manager, tunnels, OTA updater
├── agent-installer/            # Windows Two-Step GUI installer (PyInstaller + Tkinter + NSSM + Session-0 task)
├── docs/                       # Conceptual documentation and team preparation materials
│   └── team/                   # Viva Q&A and per-member role preparation guides
├── reports/                    # Reports, presentation content, SRS and diagrams
│   └── srs/                    # Software Requirements Specification (PDF, LaTeX and logo)
├── docker-compose.yml          # Local PostgreSQL development stack
└── README.md                   # Project overview and quick-start guide
```

---

## Documentation and Reports

- **Conceptual & Viva Documentation (`docs/`):**
  - [Documentation Index](docs/README.md)
  - [01 — Project Overview & Tech Stack](docs/01_PROJECT_OVERVIEW_AND_TECH_STACK.md)
  - [02 — Hosting & Deployment](docs/02_HOSTING_AND_DEPLOYMENT.md)
  - [03 — Edge Agent & Two-Step Installer](docs/03_AGENT_AND_INSTALLER.md)
  - [04 — Container URLs & Access Bridges](docs/04_CONTAINER_URLS_AND_ACCESS.md)
  - [05 — Scheduling, Availability & Governance](docs/05_SCHEDULING_AVAILABILITY_AND_GOVERNANCE.md)
  - [06 — Complete Features Guide](docs/06_COMPLETE_FEATURES_GUIDE.md)
  - Team preparation materials: [Viva Q&A & Design Defense](docs/team/07_VIVA_QA_AND_DESIGN_DEFENSE.md)
  - Individual Role Guides: [Member 1](docs/team/ROLE_MEMBER_1_CLOUD_BROKER_AND_SCHEDULER.md), [Member 2](docs/team/ROLE_MEMBER_2_COMPUTE_NODE_AND_DOCKER.md), [Member 3](docs/team/ROLE_MEMBER_3_INFRA_NETWORKING_AND_SECURITY.md), [Member 4](docs/team/ROLE_MEMBER_4_FULLSTACK_WEB_PLATFORM.md)
- **Academic Reports (`reports/`):**
  - [End-Term Project Report (PDF)](reports/CampusCompute_Final_Report.pdf) & [LaTeX Source](reports/CampusCompute_Final_Report.tex)
  - [End-Term Presentation Content (12 Slides)](reports/CampusCompute_EndTerm_PPT_Content.md)
  - [Updated System Diagrams (`reports/diagrams/`)](reports/diagrams/)
  - [Software Requirements Specification (SRS, PDF)](reports/srs/CampusCompute_SRS.pdf) & [LaTeX Source](reports/srs/CampusCompute_SRS.tex)

---

## Getting Started

### Prerequisites
- **Java:** JDK 17+ (`JAVA_HOME` configured)
- **Node.js:** 18+ with npm
- **Python:** 3.11+
- **Docker:** 24+ (Linux/macOS Docker Engine or Windows Docker Desktop / WSL2)
- **PostgreSQL:** 15+ (local via `docker-compose.yml` or Neon cloud)

### Local Development Setup

1. **Clone the repository:**
   ```bash
   git clone https://github.com/rajrishu1401/CampusCompute.git
   cd CampusCompute
   ```

2. **Start PostgreSQL locally (optional if using Neon):**
   ```bash
   docker-compose up -d
   ```

3. **Run the Spring Boot Control Plane (`backend/`):**
   ```bash
   cd backend
   ./mvnw spring-boot:run
   ```

4. **Run the React Frontend (`frontend/`):**
   ```bash
   cd frontend
   npm install
   npm run dev
   ```

5. **Run the Compute Edge Agent (`agent/`):**
   ```bash
   cd agent
   pip install -r requirements.txt
   python src/main.py
   ```
   On Windows lab desktops, use the packaged Two-Step installer in `agent-installer/` (`CampusCompute-Agent-Installer.exe`), which automates WSL2/Docker setup and Session-0 NSSM service registration before prompting for a 10-minute admin enrollment token.

---

## Verification and Testing

- **Backend Automated Tests (`backend/`):** `20 / 20` JUnit 5 + Mockito tests passing (`AdaptiveSchedulerStrategyTest`, `LabAndFacultyManagementTest`, `AuthRateLimiterAndAccessTest`, `QuotaServiceTest`).
- **Agent Automated Tests (`agent/`):** `6 / 6` Python `unittest` tests passing (`test_agent_core.py`).
- **Frontend Production Bundle (`frontend/`):** Clean Vite compilation (`npm run build`).
- **Multi-Device Physical Lab Validation:** Verified across physical Windows nodes (`LAPTOP-IQ7I38PQ`, `DESKTOP-VAQKV4S`, `TSK`, `SOCS LAB`, `SOCS LAB 2`) covering closed-lab guards, IST/IANA overlap rejections, Restart Guards, lab-scoped faculty container management, Cloudflare Quick Tunnels, and `cc_tunnel` TCP bridging.

---

## Academic Context and Team

- **Institution:** Department of Systemics, School of Computer Science, University of Petroleum and Energy Studies (UPES), Dehradun
- **Program:** B.Tech Computer Science and Engineering — Major Project (August 2026 – December 2026)
- **Project Guide:** Dr. Mohd. Hanief Wani, Assistant Professor, School of Computer Science, UPES
- **Team Members:**
  - **Kuldeep Chaudhary** (`R2142231020`) — FullStack AI
  - **Rishu Raj** (`R2142230992`) — CCVT
  - **Daksh Mehrotra** (`R2142231932`) — CCVT
  - **Krishna Bisht** (`R2142231009`) — CCVT
