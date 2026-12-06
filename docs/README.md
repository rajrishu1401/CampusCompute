# CampusCompute — Conceptual Documentation Suite

Welcome to the complete conceptual documentation for **CampusCompute**, a multi-tenant, timetable-governed private academic cloud that turns idle university laboratory computers into an on-demand containerized computing platform for students.

All documents in this guide focus purely on **architecture, workflows, and engineering concepts** (with no source code), explaining how every layer works end-to-end.

---

## Documentation Index

| Document | Focus Area | What You Will Learn |
| :--- | :--- | :--- |
| [01 — Project Overview & Tech Stack](01_PROJECT_OVERVIEW_AND_TECH_STACK.md) | Vision & Technologies | What CampusCompute solves, institutional compute economics, and every technology powering the frontend, backend, database, agent, and tunneling layers. |
| [02 — Hosting & Deployment Architecture](02_HOSTING_AND_DEPLOYMENT.md) | Cloud & Campus Edge | How Vercel, Render, Neon PostgreSQL, GitHub Releases, Cloudflare Edge, and physical campus lab machines connect seamlessly without university firewall changes. |
| [03 — Compute Agent & Windows Installer](03_AGENT_AND_INSTALLER.md) | Edge Nodes & Onboarding | How the two-step installer prepares lab PCs, how the 10-minute token exchanges into a persistent secret, Session-0 Docker recovery, heartbeats, and OTA self-updates. |
| [04 — Service URLs, Tunneling & Terminals](04_CONTAINER_URLS_AND_ACCESS.md) | Networking & Access | How public HTTPS URLs (`trycloudflare.com`) are generated for web containers, how raw TCP bridging works for databases, and how browser terminals stream over WebSockets. |
| [05 — Scheduling, Availability & Governance](05_SCHEDULING_AVAILABILITY_AND_GOVERNANCE.md) | Core Algorithms & Security | Adaptive 5-factor scheduling, closed/faculty-less lab blocking, IANA timezone bookings, the 48-hour sweep-line availability engine, and multi-layer RBAC security. |
| [06 — Complete Features Guide](06_COMPLETE_FEATURES_GUIDE.md) | Portals & Capabilities | Exhaustive feature walkthrough for Organization Admins, Lab Faculty, Students, and Root Administrators. |
| [07 — Viva Q&A & Design Defense](07_VIVA_QA_AND_DESIGN_DEFENSE.md) | Exam & Defense Prep | Architectural "Why X vs Y?" trade-offs, entity schema walkthrough, failure edge cases, testing evidence, and honest limitations. |

---

## Team Member Role-Specific Viva Study Guides

| Team Member | Primary Role | Study & Viva Sheet |
| :--- | :--- | :--- |
| **Member 1 – Cloud A** | Cloud Broker & Scheduler | [ROLE_MEMBER_1_CLOUD_BROKER_AND_SCHEDULER.md](ROLE_MEMBER_1_CLOUD_BROKER_AND_SCHEDULER.md) |
| **Member 2 – Cloud B** | Compute Node & Docker | [ROLE_MEMBER_2_COMPUTE_NODE_AND_DOCKER.md](ROLE_MEMBER_2_COMPUTE_NODE_AND_DOCKER.md) |
| **Member 3 – Cloud C** | Infrastructure, Networking & Monitoring | [ROLE_MEMBER_3_INFRA_NETWORKING_AND_SECURITY.md](ROLE_MEMBER_3_INFRA_NETWORKING_AND_SECURITY.md) |
| **Member 4 – Full Stack** | Web Platform | [ROLE_MEMBER_4_FULLSTACK_WEB_PLATFORM.md](ROLE_MEMBER_4_FULLSTACK_WEB_PLATFORM.md) |

---

## Quick Architectural Summary

CampusCompute divides responsibility cleanly into three operational tiers:

1. **Managed Cloud Control Plane (Stateless UI + API + Database):**
   - **Frontend SPA (Vercel):** Serves tailored workspaces for Students, Lab Faculty, Org Admins, and Root Admins.
   - **Control Plane API (Render / Spring Boot):** Enforces Role-Based Access Control (RBAC), schedules workloads onto healthy lab nodes, checks academic lab timetables, tracks container lifetimes, and multiplexes WebSocket streams.
   - **Relational Database (Neon PostgreSQL):** Stores institutions, users, labs, registered devices, container records, enrollment tokens, and timezone-aware class reservations.
2. **Campus Edge Agents (Python Daemon inside Laboratories):**
   - Runs silently as a native Windows Service (or Linux systemd unit) on lab computers.
   - Initiates an **outbound** encrypted WebSocket connection to the cloud control plane so no inbound campus firewall ports ever need to be opened.
   - Executes Docker containers locally with strict hardware limits and streams real-time health telemetry every 30 seconds.
3. **Zero-Config Networking & Reverse Tunneling:**
   - Bridges interactive browser shells (`xterm.js`), public HTTPS URLs via Cloudflare Quick Tunnels, and raw TCP client tools (e.g., PostgreSQL tools) straight to containers running behind university NAT.
