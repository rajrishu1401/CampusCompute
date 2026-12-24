# Member 4 (Full Stack) — Web Platform Study & Viva Guide

**Primary Role:** Web Platform (Full Stack)  
**Main Ownership:** React 18 Multi-Portal UI, REST & WebSocket API Integration, UX Flows Across Student / Lab Faculty / Org Admin / Root Portals, Availability Explorer & Terminal Interface

---

## 1. Your 30-Second Viva Pitch

> "I designed and built the multi-portal web platform and frontend-to-backend integration layer using React 18, Material UI v5, Redux Toolkit, Axios, and `xterm.js`. Based on the user's authenticated role, the platform routes automatically into tailored Student, Lab Faculty, Organization Admin, or Root portals—enabling one-click workload presets, duration-aware launches with inline diagnostic feedback, a 48-hour Availability Explorer with Gantt timelines, interactive browser terminals, faculty lab booking & container management, and streamlined admin CSV onboarding and lab transfers."

---

## 2. Core Engineering Concepts You Must Master

### A. Single Page Application (SPA) Architecture & Role-Based Routing
- Built with **React 18** and bundled via **Vite** for fast development and lean static production chunks served from Vercel CDN.
- **Redux Toolkit** holds authenticated session state (`user`, `role`, `mustChangePassword`), while protected route guards route users automatically to `/student`, `/faculty`, `/admin`, or `/root`—and force temporary-password users onto the Change Password workflow before accessing any dashboard.

### B. Centralized HTTP Client & Interceptor Lifecycle (Axios)
- All REST calls flow through a shared Axios client configured via environment API base URLs:
  - **Request Interceptor:** Automatically attaches `Authorization: Bearer <jwt>` headers cleanly on every request.
  - **Response Interceptor:** Handles expired tokens (`401`), rate-limit lockouts (`429`), and cleanly bubbles structured backend error diagnostics (such as `NoDeviceAvailableException` messages explaining why a requested container duration collided with an upcoming class) straight into inline Material UI alerts.

### C. Student Portal UX Workflows
1. **Student Dashboard (`/student`):** Real-time remaining quota metrics (containers, CPU cores, RAM left) and quick launch shortcuts.
2. **Workload Presets & Duration Launcher (`/student/containers`):**
   - Eliminates Docker guesswork via curated presets (**Ubuntu Shell**, **Nginx Web**, **Python HTTP**, **PostgreSQL DB**, **Node.js App**, plus **Custom Image**).
   - Configures CPU cores (`1–8`), RAM (`1–16 GB`), Disk (`10–100 GB`), Exposed Ports, Environment Variables, Custom Command, and **Required Duration** (`30m`–`24h` presets or custom `5–10,080` minutes).
   - **Pre-Fill Integration:** Clicking a duration or slot inside Availability Explorer opens this launcher pre-populated with valid resources and duration.
3. **Public Access Modal & Browser Terminal (`/student/terminal/:containerId`):**
   - Displays clickable `https://*.trycloudflare.com` quick-tunnel URLs or lets students download `cc_tunnel_<port>.py` with one click.
   - Embeds full-screen **`xterm.js`** connected over WSS (`/ws/terminal/{id}?token=<jwt>`) with resize support and clean reconnect/exit feedback.
4. **Resource & Time Availability Explorer (`/student/availability`):**
   - Renders four summary KPI cards (**Available Nodes Right Now**, **Best Single Node Free Now**, **Paused/Unavailable Breakdown: `booked`, `closed`, `offline`**, **Remaining Quota**).
   - **Duration Matrix Table:** Shows exact Eligible Nodes, Max CPU, Max RAM, and Max Disk per lifetime tier (`30m`–`24h`) with one-click **Use Duration** launch.
   - **48-Hour Gantt Timeline:** Visualizes per-node color-coded availability strips (`Free`, `Free until class`, `Booked`, `Closed (No Faculty)`, `Offline`) alongside exact `From -> To` open windows and `earliestFutureAvailable` alerts.
   - **Earliest Window Feasibility Finder:** Interactive search widget finding the earliest launchable window across all campus hardware for custom specs.

### D. Lab Faculty Portal UX Workflows
1. **My Labs & Timetable Governance (`/faculty`):**
   - Shows assigned labs with building/room chips, individual device online/offline pills, and live **`OPEN (Pooling Active)`** vs. **`BOOKED NOW`** badges.
   - **IANA Timezone Booking Dialog:** Captures the browser's exact IANA timezone cleanly (`Intl.DateTimeFormat().resolvedOptions().timeZone`) when creating one-time events or weekly recurring class bookings so schedules always stay accurate regardless of cloud server location.
2. **Lab Containers Console (`/faculty/containers`):**
   - Gives faculty dedicated visibility and **Stop / Delete** action buttons exclusively over student containers executing on devices belonging to their assigned laboratories.

### E. Organization Admin Portal UX Workflows
1. **Cluster Health & CSV Analytics Export (`/admin`):** Visual cluster resource gauges plus one-click browser CSV export of hardware utilization.
2. **Computer Labs (`/admin/labs`) & Lab Faculty (`/admin/faculty`):**
   - Create labs with **optional managing faculty**; unsupervised rooms clearly display **`CLOSED (No Faculty)`** badges.
   - **Assign Lab Dropdown (Faculty Page):** Shows all unassigned labs AND labs assigned to *other* faculty (excluding labs already owned by the current row), opening a **confirmation dialog** before transferring ownership—making faculty swaps intentional and safe.
   - **Single & Bulk CSV Cohort Upload:** Creates Faculty and Student rosters from CSV files and displays a clean downloadable temporary password table for first-time logins.
3. **Devices (`/admin/devices`) & Containers (`/admin/containers`):**
   - Two-step onboarding helper generating 10-minute enrollment tokens alongside the Windows `.exe` installer link, Lab Group chip assignment/detachment, live CPU/RAM/version telemetry, and org-wide container management.

---

## 3. Member 4 Viva Questions & Model Answers

1. **Q: Why use React + Material UI + Redux Toolkit instead of server-rendered HTML templates (Thymeleaf/JSP)?**  
   **A:** CampusCompute behaves like an interactive cloud console (AWS EC2 / Portainer) featuring live container state polling, Gantt availability timelines, dynamic preset dialogs, CSV upload previews, and an embedded `xterm.js` WebSocket terminal—all requiring rich client-side state and instant transitions.

2. **Q: How does the frontend guarantee a Lab Faculty member's booking works accurately in Indian Standard Time (`Asia/Kolkata`)?**  
   **A:** Whenever a faculty member submits a booking dialog, the frontend automatically reads the browser's exact IANA timezone identifier via the JavaScript Internationalization API and sends it alongside the booking times, eliminating UTC cloud-server timezone drift.

3. **Q: Why did you filter the "Assign Lab" dropdown on the Faculty page to exclude labs already assigned to that faculty, while keeping labs from *other* faculty?**  
   **A:** Assigning an already-assigned lab to the same person is redundant, whereas showing labs owned by other faculty allows admins to reassign labs cleanly in one step—protected by a **Transfer Confirmation Dialog** so accidental clicks don't reassign supervision unnoticed.

4. **Q: How does the Student UI help users avoid launching a container that fails scheduling?**  
   **A:** Before submitting, students can check the **Resource & Time Availability Explorer** (Duration Matrix, 48h Gantt bars, Earliest Window Finder) and click **Use Duration** to pre-fill valid specs. If they still hit a booking conflict or closed lab, Axios forwards the backend's exact diagnostic message directly into the dialog.

5. **Q: How are user sessions secured in the React frontend?**  
   **A:** Every API request carries a signed JWT Bearer token via Axios interceptors; route guards prevent cross-portal navigation (e.g., Students cannot open `/admin` or `/faculty`); bulk-created users with `mustChangePassword=true` are forced to rotate their password on first login; and the backend re-verifies every RBAC rule server-side regardless of frontend state.

6. **Q: How does `xterm.js` integrate into React cleanly without dropping keystrokes or leaking sockets?**  
   **A:** On terminal component mount, `xterm.js` initializes an interactive canvas paired with a WebSocket connection carrying `?token=<jwt>`, attaches `onData` and window resize handlers, sends periodic 30-second keepalive pings, and cleanly closes the socket during React unmount cleanup.

7. **Q: How does the CSV Bulk Upload work smoothly for admins without refreshing the page?**  
   **A:** The frontend parses and previews student/faculty CSV rosters cleanly (using PapaParse / structured validation), submits them to the backend batch creation endpoint, and renders the returned temporary credentials immediately so admins can distribute passwords or export them.

8. **Q: How do you verify there are zero UI syntax or build regressions before deploying to Vercel?**  
   **A:** By running the production **Vite build (`npm run build`)**, which compiles and bundles all JSX, MUI themes, routes, and portal chunks with zero build errors.
