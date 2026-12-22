# GCP Cloud SQL Monitoring & ErrorLog — Administrator Handout & Setup Guide

This document describes what is required in **Google Cloud Platform (GCP)** and **Cloud SQL for PostgreSQL** so that **DbxTune (`PostgresTune`)** can collect:
1. **PostgreSQL internal metrics** (via standard JDBC/SQL connection on port `5432`).
2. **OS / Host metrics** (`CmOsMpstat`, `CmOsVmstat`, `CmOsMeminfo`, `CmOsIostat`, `CmOsDiskSpace`, `CmOsNwInfo`, `CmOsUptime`) via the **Google Cloud Monitoring API**.
3. **PostgreSQL Server ErrorLog & `auto_explain` plans** (`CmErrorLog`) via the **Google Cloud Logging API**.

---

## 1. Architecture & Frequently Asked Questions

### Q1: Do we need one "global" Service Account (`dbxtune`) or one per Postgres instance?
* **Recommended: One single "global" Service Account** (e.g., `dbxtune-monitor@<host-project>.iam.gserviceaccount.com`).
* A single `dbxtune-monitor` Service Account can monitor **all** Cloud SQL instances in a project — and even across **multiple GCP projects**!
  * **Single Project:** Grant the IAM roles once at the **Project** level. The Service Account automatically has read-only access to metrics and logs for all Cloud SQL instances in that project.
  * **Multiple Projects:** Do **not** create separate Service Accounts or key files per project if you don't want to. Simply grant the same `dbxtune-monitor@...` Service Account email the required read-only roles on each target GCP project (or once at the **Folder / Organization** level). DbxTune passes the target `project_id` and `instance_id` in each API request while authenticating as that single Service Account.

### Q2: How does authentication differ between a GCP VM vs. an On-Prem / External VM?
| Feature | Scenario A: Running on a GCP Compute Engine VM | Scenario B: Running on an On-Premises VM or Another Cloud |
| :--- | :--- | :--- |
| **How DbxTune Authenticates** | **Attached VM Service Account** (via GCE Metadata Server `169.254.169.254` / Application Default Credentials). | **Service Account JSON Key File** (or Workload Identity Federation JSON / `gcloud auth application-default login`). |
| **JSON Key File Needed?** | **No** (Zero keys to manage or rotate!). | **Yes** — place a read-only JSON key file on the collector VM (e.g., `/etc/dbxtune/gcp-dbxtune-sa.json`, `chmod 600`). |
| **VM Access Scope** | VM must have OAuth scope `https://www.googleapis.com/auth/cloud-platform` (standard when assigning a custom Service Account). | N/A (scope is embedded automatically by DbxTune when using the JSON key file). |

---

## 2. Handout for the GCP Administrator

> [!IMPORTANT]
> Copy or hand the section below to your GCP Administrator. Every permission listed below is strictly **read-only**.

### Part A: Enable Required GCP APIs (in each monitored GCP Project)
Ensure the following APIs are enabled in the project(s) hosting the Cloud SQL instances:
1. **Cloud Monitoring API** (`monitoring.googleapis.com`) — *Host/OS metrics*
2. **Cloud Logging API** (`logging.googleapis.com`) — *Postgres ErrorLog & `auto_explain` plans*
3. **Cloud Trace API** (`cloudtrace.googleapis.com`) — *Optional: GCP Query Insights execution plans*
4. **Cloud SQL Admin API** (`sqladmin.googleapis.com`) — *Backup history, backup configuration and the "old backup" alarm (usually already enabled on projects that use Cloud SQL)*

```bash
gcloud services enable monitoring.googleapis.com logging.googleapis.com cloudtrace.googleapis.com sqladmin.googleapis.com \
  --project=<TARGET_PROJECT_ID>
```

---

### Part B: Create the Service Account & Grant Read-Only IAM Roles

Create **one** Service Account named `dbxtune-monitor`:

```bash
gcloud iam service-accounts create dbxtune-monitor \
  --display-name="DbxTune Read-Only Monitoring & Log Reader" \
  --project=<ADMIN_OR_TARGET_PROJECT_ID>
```

Grant the following **read-only** IAM roles on every GCP project that contains Cloud SQL instances to be monitored:

| IAM Role | Role ID | Why DbxTune Needs It |
| :--- | :--- | :--- |
| **Monitoring Viewer** *(Mandatory)* | `roles/monitoring.viewer` | Reads `cloudsql.googleapis.com/database/*` time-series metrics (CPU, Memory, Disk I/O, Disk Space, Network, Uptime). |
| **Logs Viewer** *(Mandatory)* | `roles/logging.viewer` | Reads `cloudsql.googleapis.com/postgres.log` entries for `CmErrorLog`, deadlock/error alarms, and Daily Summary Report analytics. |
| **Cloud Trace User** *(Recommended)* | `roles/cloudtrace.user` | Reads sampled execution plans captured by **Cloud SQL Query Insights** (`cloudtrace.traces.list` / `cloudtrace.traces.get`). |
| **Cloud SQL Viewer** *(Recommended)* | `roles/cloudsql.viewer` | Reads the **backup history** and the **backup configuration** (`cloudsql.backupRuns.list` / `cloudsql.instances.get`) for the Daily Summary Report section "Backup History" and the `CmBackupStatus` alarms (old backup, failed backup, backups disabled). Without it the report says that the history cannot be read. |
| **Cloud SQL Instance User** *(For IAM DB Login)* | `roles/cloudsql.instanceUser` | Required **only if** using the `dbxtune-monitor` Service Account to log into PostgreSQL directly without a SQL password (Cloud SQL IAM Database Auth). |
| **Cloud SQL Client** *(For IAM DB Login / Proxy)* | `roles/cloudsql.client` | Required alongside `roles/cloudsql.instanceUser` for IAM DB authentication or Cloud SQL Auth Proxy. |

```bash
SA_EMAIL="dbxtune-monitor@<ADMIN_OR_TARGET_PROJECT_ID>.iam.gserviceaccount.com"

# Repeat for each <TARGET_PROJECT_ID> (or grant once at the Folder/Org level):
gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/monitoring.viewer"

gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/logging.viewer"

gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/cloudtrace.user"

# Backup history + backup configuration (Daily Summary Report, old/failed backup alarms):
gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/cloudsql.viewer"

# If also using 'dbxtune-monitor' for passwordless PostgreSQL login (Cloud SQL IAM DB Auth):
gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/cloudsql.instanceUser"

gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/cloudsql.client"

# Least privilege alternative to 'roles/cloudsql.viewer': a custom role with only the two permissions DbxTune uses
# gcloud iam roles create dbxtuneBackupReader --project=<TARGET_PROJECT_ID> \
#   --title="DbxTune Backup Reader" --permissions=cloudsql.backupRuns.list,cloudsql.instances.get
# gcloud projects add-iam-policy-binding <TARGET_PROJECT_ID> \
#   --member="serviceAccount:${SA_EMAIL}" --role="projects/<TARGET_PROJECT_ID>/roles/dbxtuneBackupReader"

# And register the Service Account as an IAM user on each Cloud SQL instance
# (Note: Cloud SQL automatically omits '.gserviceaccount.com' from the Postgres role name):
gcloud sql users create dbxtune-monitor@<ADMIN_OR_TARGET_PROJECT_ID>.iam \
  --instance=<INSTANCE_ID> \
  --type=CLOUD_IAM_SERVICE_ACCOUNT \
  --project=<TARGET_PROJECT_ID>
```

#### Special Case: Centralized Logging Project (`_Default` Sink Disabled)

Many enterprise / multi-team GCP organizations disable the local **`_Default`** Log Router sink in application projects and route all logs via a sink to a **centralized logging project & custom log bucket** (e.g., `projects/<CENTRAL_LOG_PROJECT>/locations/<REGION>/buckets/<CENTRAL_BUCKET>`).

In that setup, `roles/logging.viewer` on `<TARGET_PROJECT_ID>` alone is **not enough** to read `postgres.log`, because the log entries physically reside in `<CENTRAL_LOG_PROJECT>`:
1. **Keep `roles/logging.viewer` on `<TARGET_PROJECT_ID>`** so DbxTune can read `/v2/projects/<TARGET_PROJECT_ID>/sinks` and **auto-detect** the central log bucket (no `-s` or `.conf` changes needed!).
2. **Grant `roles/logging.viewAccessor` on a Log View inside `<CENTRAL_BUCKET>`** using either Option A or Option B below:

```bash
# Option A (Recommended — Least Privilege, One-Time Per Central Bucket):
# Create a dedicated Log View named 'cloudsql' that exposes ONLY Cloud SQL logs
# (hides GKE / application logs), covering ALL projects routed into that central bucket:
gcloud logging views create cloudsql \
  --project=<CENTRAL_LOG_PROJECT> \
  --location=<BUCKET_LOCATION> \
  --bucket=<CENTRAL_BUCKET> \
  --log-filter='resource.type="cloudsql_database"' \
  --description="Read-only view of Cloud SQL logs for DbxTune monitoring"

gcloud logging views add-iam-policy-binding cloudsql \
  --project=<CENTRAL_LOG_PROJECT> \
  --location=<BUCKET_LOCATION> \
  --bucket=<CENTRAL_BUCKET> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/logging.viewAccessor"

# Option B (Alternative — Reuse an Existing Log View or '_AllLogs'):
# If you grant access to 'views/<TARGET_PROJECT_ID>', 'views/cloudsql', 'views/dbxtune',
# or 'views/_AllLogs', DbxTune auto-detects it automatically with zero config changes!
gcloud logging views add-iam-policy-binding <VIEW_ID> \
  --project=<CENTRAL_LOG_PROJECT> \
  --location=<BUCKET_LOCATION> \
  --bucket=<CENTRAL_BUCKET> \
  --member="serviceAccount:${SA_EMAIL}" \
  --role="roles/logging.viewAccessor"
```

> [!TIP]
> **Zero CLI / `-s` changes required:** As long as the Log View is named `cloudsql`, `dbxtune`, `<TARGET_PROJECT_ID>`, `_AllLogs`, or `_Default` (or the Service Account also has `logging.views.list` on `<CENTRAL_BUCKET>`), DbxTune discovers the sink and Log View automatically! Only if the platform team uses a custom view name (or routes via an invisible Folder/Org sink) do you need to set `conn.hostmon.cloud.logResourceNames` in `.conf` (supports `{project}` placeholder).

---

### Part C: Attach Credentials to the DbxTune Collector VM

#### Option 1 — DbxTune Runs on a **GCP Compute Engine VM** *(Recommended)*
1. **Attach the Service Account to the GCP VM** (no JSON key file needed):
   * In the VM configuration, set **Service Account** = `dbxtune-monitor@...`
   * Set **Access Scopes** = `Allow full access to all Cloud APIs` (`https://www.googleapis.com/auth/cloud-platform`) — IAM roles still restrict the VM strictly to `monitoring.viewer` and `logging.viewer`.
   ```bash
   gcloud compute instances set-service-account <DBXTUNE_VM_NAME> \
     --zone=<ZONE> \
     --service-account="${SA_EMAIL}" \
     --scopes="https://www.googleapis.com/auth/cloud-platform"
   ```
2. **Outbound Network from the GCP VM:**
   * **To Cloud SQL:** TCP port `5432` to the Cloud SQL Private IP (via VPC / Shared VPC / Peering) or Authorized Public IP.
   * **To Google APIs (`monitoring.googleapis.com` & `logging.googleapis.com`):** Outbound HTTPS (`443`). If the GCP VM does **not** have an external IP and has no Cloud NAT, enable **Private Google Access** on the VM's subnet.

#### Option 2 — DbxTune Runs on a **Plain VM (On-Premises or Another Cloud)**
1. **Generate a Service Account JSON Key File** (or Workload Identity Federation credential config):
   ```bash
   gcloud iam service-accounts keys create gcp-dbxtune-sa.json \
     --iam-account="${SA_EMAIL}"
   ```
2. Copy `gcp-dbxtune-sa.json` to the DbxTune collector host (e.g. `/etc/dbxtune/gcp-dbxtune-sa.json`) and restrict permissions:
   ```bash
   chmod 600 /etc/dbxtune/gcp-dbxtune-sa.json
   ```
3. **Outbound Network from the On-Prem / External VM:**
   * **To Cloud SQL:** TCP port `5432` (via Cloud VPN / Cloud Interconnect to Private IP, Cloud SQL Auth Proxy, or Authorized Public IP).
   * **To Google APIs:** Outbound HTTPS (`443`) to:
     * `oauth2.googleapis.com` (token refresh)
     * `monitoring.googleapis.com` (metrics)
     * `logging.googleapis.com` (errorlog)

---

### Part D: SQL Commands & Database Flags Inside Cloud SQL for PostgreSQL

*(Also see [postgres.txt](postgres.txt) for the general Postgres setup reference.)*

#### 1. SQL Commands (Run as `postgres` / `cloudsqlsuperuser`)

Connect to the Cloud SQL instance as `postgres` (or another login with `cloudsqlsuperuser`) and execute:

```sql
-- =====================================================================
-- 1. REQUIRED: Grant 'pg_monitor' to the monitoring login
--    RECOMMENDED (PG 14+): Also grant 'pg_read_all_data' so CmPgTableBloat
--    can estimate Table & B-Tree Index bloat from pg_stats with ZERO
--    heap/index disk I/O (pg_stats only shows columns the login may SELECT).
--    SECURITY: it gives SELECT on ALL data, see the note below this block.
--    Choose EITHER Way 1A (IAM Service Account) OR Way 1B (SQL Password):
-- =====================================================================

-- Way 1A (Recommended on Cloud SQL): Use the 'dbxtune-monitor' GCP Service Account (NO SQL password!)
--   Prerequisite: 'cloudsql.iam_authentication = on' and 'gcloud sql users create ... --type=CLOUD_IAM_SERVICE_ACCOUNT'
GRANT pg_monitor       TO "dbxtune-monitor@<PROJECT_ID>.iam";
GRANT pg_read_all_data TO "dbxtune-monitor@<PROJECT_ID>.iam";  -- Recommended (PG 14+): Table & B-Tree Index bloat via pg_stats (zero disk I/O)

-- Way 1B (Alternative): Built-in PostgreSQL login with a password
-- CREATE ROLE dbxtune LOGIN PASSWORD 'the-long-and-arbitrary-password';
-- GRANT pg_monitor       TO dbxtune;
-- GRANT pg_read_all_data TO dbxtune;  -- Recommended (PG 14+): Table & B-Tree Index bloat via pg_stats (zero disk I/O)

-- =====================================================================
-- 2. RECOMMENDED EXTENSIONS (in the 'postgres' database)
--    Note: On Cloud SQL, 'pg_stat_statements' is already in
--    shared_preload_libraries by default, so no restart is needed.
-- =====================================================================
\c postgres

-- Top SQL statements ('Statements' tab, DSR 'Top SQL' & index analysis):
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

-- Optional: Buffer cache inspection ('Buffer Cache' tabs):
CREATE EXTENSION IF NOT EXISTS pg_buffercache;

-- Optional: Wait event sampling ('Server Wait' & 'PID Wait' tabs)
-- Only if database flag 'cloudsql.enable_pg_wait_sampling = on' is set:
-- CREATE EXTENSION IF NOT EXISTS pg_wait_sampling;
-- GRANT EXECUTE ON FUNCTION pg_wait_sampling_reset_profile() TO "dbxtune-monitor@<PROJECT_ID>.iam"; -- (or TO dbxtune)

-- =====================================================================
-- 3. OPTIONAL (Only on a Primary instance that has Read Replicas):
--    Allows PostgresTune to measure replica replay lag even when the
--    primary is otherwise idle (updated once every 5 minutes).
-- =====================================================================
\c postgres
CREATE TABLE IF NOT EXISTS public.postgrestune_ha_dummy_update (
    id                varchar(36),
    primaryServerName varchar(80),
    ts                timestamptz,
    PRIMARY KEY (id)
);
GRANT SELECT, INSERT, UPDATE, DELETE ON public.postgrestune_ha_dummy_update TO "dbxtune-monitor@<PROJECT_ID>.iam"; -- (or TO dbxtune)
```

> [!IMPORTANT]
> **Security: what `pg_read_all_data` gives the login.**
> - It gives the monitoring login **SELECT on every table, view and sequence in every database** (Postgres 14+). PostgresTune itself never selects from user tables: it only reads `avg_width` and `null_frac` from `pg_stats` to estimate bloat. But the login *could* read all data, so treat its credentials (or the `dbxtune-monitor` service account) accordingly.
> - `pg_stats` itself holds **sample data values**: the columns `most_common_vals` and `histogram_bounds` contain real values from the tables. They become visible to the login with this grant.
> - Decide with your security team whether this is acceptable. **Without the grant only the bloat numbers are missing** (the 'Table Bloat' tab, the TableBloat alarm and the DSR section 'Table & Index Bloat' show `missing_stats = true`); everything else works with `pg_monitor` alone.

> [!NOTE]
> **What is NOT needed on GCP Cloud SQL:**
> - You do **not** need `GRANT pg_read_server_files TO dbxtune;` or `CREATE EXTENSION file_fdw;` on Cloud SQL, because `CmErrorLog` reads the server log via the **GCP Cloud Logging API** (`roles/logging.viewer`).
> - You do **not** need `CREATE EXTENSION pgstattuple;` in every database (bloat is estimated purely from `pg_stats` + `pg_class` with zero heap/index disk I/O once `pg_read_all_data` is granted), and you do **not** need `cloudsqlsuperuser`.
> - *(Note on On-Premises / Self-Managed Postgres VM: If monitoring a self-managed Postgres server via SQL instead of Cloud Logging, also run `GRANT pg_read_server_files TO dbxtune;` and set `logging_collector = on` and `log_destination = 'stderr,jsonlog'`.)*

---

#### 2. Recommended Cloud SQL Database Flags (in GCP Console / `gcloud` / Terraform)

On Cloud SQL, `ALTER SYSTEM` is not allowed; server parameters are configured via **Cloud SQL Database Flags**:

| Category | Cloud SQL Database Flag | Recommended Value | What It Enables in DbxTune |
| :--- | :--- | :--- | :--- |
| **IAM DB Auth** *(if using Way 1A)* | `cloudsql.iam_authentication` | `on` | Allows `dbxtune-monitor@<PROJECT_ID>.iam` to log into PostgreSQL using a GCP OAuth2 token instead of a password. |
| **SQL & I/O Stats** | `pg_stat_statements.max` | `10000` | Tracks up to 10,000 distinct statements (default 5,000). |
| **SQL & I/O Stats** | `pg_stat_statements.track` | `top` *(or `all`)* | Tracks top-level statements (`all` also tracks statements inside PL/pgSQL functions). |
| **SQL & I/O Stats** | `track_io_timing` | `on` | **Critical:** Measures read/write I/O time per statement, table, and database (otherwise I/O times are `0`). |
| **SQL & I/O Stats** | `track_wal_io_timing` | `on` | Measures WAL write/sync I/O times (Postgres 14+). |
| **SQL & I/O Stats** | `track_functions` | `pl` | Populates the `Function Info` (`CmPgFunctions`) tab. |
| **SQL & I/O Stats** | `track_activity_query_size` | `4096` | Prevents active SQL text in `pg_stat_activity` from being truncated at 1024 bytes *(requires restart)*. |
| **Wait Sampling** *(optional)* | `cloudsql.enable_pg_wait_sampling` | `on` | Loads `pg_wait_sampling` on Cloud SQL *(requires restart, then `CREATE EXTENSION pg_wait_sampling;`)*. |
| **Wait Sampling** *(optional)* | `pg_wait_sampling.profile_queries` | `none` | Reduces `pg_wait_sampling` memory/CPU overhead on servers with many short connections. |
| **ErrorLog Analytics** | `log_error_verbosity` | `verbose` | Emits exact **SQLSTATE codes** (e.g., `40P01`, `23505`) in every log line. |
| **ErrorLog Analytics** | `log_checkpoints` | `on` | Logs checkpoint buffer writes and `fsync` latency spikes. |
| **ErrorLog Analytics** | `log_autovacuum_min_duration` | `0` *(or `1000` ms)* | Logs autovacuum/autoanalyze runs, wraparound vacuums, I/O rates, and unremovable dead tuples. |
| **ErrorLog Analytics** | `log_temp_files` | `0` | Logs queries that spill temporary files to disk. |
| **ErrorLog Analytics** | `log_lock_waits` | `on` | Logs lock waits exceeding `deadlock_timeout` with blocking process details. |
| **ErrorLog Analytics** | `log_min_duration_statement` | e.g. `1000` (1s) | Logs slow statements for top-slow-query aggregation in DSR. |
| **Execution Plans** *(optional)* | `cloudsql.enable_auto_explain` | `on` | Loads `auto_explain` on Cloud SQL *(requires restart)*. Required master flag before any `auto_explain.*` flag takes effect. |
| **Execution Plans** *(optional)* | `auto_explain.log_min_duration` | e.g. `1000` *(or `5000`)* | Logs execution plans for statements running longer than this (ms). Use `3000`–`5000` on busy prod to avoid flooding Cloud Logging. |
| **Execution Plans** *(required with `auto_explain`)* | `auto_explain.log_verbose` | `on` | **Critical on Cloud SQL:** emits `Query Identifier` inside the logged plan (PG 14+ with `compute_query_id` active). Without it, Cloud Logging rows have no `query_id` and PostgresTune **cannot** store plans in `MonDdlStorage` or `CmActiveStatements.query_plan`. |
| **Execution Plans** *(optional)* | `auto_explain.log_analyze` | `on` | Includes actual row counts and execution times in logged plans. *(Note: instruments every query; if CPU overhead appears on high-QPS prod, set `auto_explain.log_timing = off` or lower `auto_explain.sample_rate`.)* |
| **Execution Plans** *(optional)* | `auto_explain.log_buffers` | `on` | Recommended when `log_analyze = on`: adds per-node shared buffer and temp spill stats to the visual plan viewer (PEV2) at minimal extra cost. |
| **Execution Plans** *(optional)* | `auto_explain.log_settings` | `on` | Prints non-default planner settings (`work_mem`, `random_page_cost`, etc.) inside each logged plan (zero query execution overhead). |
| **Execution Plans** *(optional)* | `auto_explain.log_format` | `json` *(or `text`)* | `json` gives the cleanest/richest visual plan parsing in PEV2; `text` is more compact in raw Cloud Logging. |

---

#### 3. Verify the `dbxtune` SQL Login

Connect as `dbxtune` and run these checks:

```sql
psql --username dbxtune --host <cloudsql-ip> --port 5432 --dbname postgres

SELECT pg_has_role('pg_monitor', 'member');                                      -- Expected: t
SELECT pg_has_role('pg_read_all_data', 'member');                                -- Expected: t (Recommended: Table & Index bloat via pg_stats)
SELECT count(*) FROM pg_stat_activity WHERE query = '<insufficient privilege>';  -- Expected: 0 (all SQL text visible)
SELECT count(*) FROM pg_stat_statements;                                         -- Expected: > 0
```

---

## 3. How to Configure DbxTune (`PostgresTune`)

### Option 1: Unattended / CLI Launch with `-u gcp` *(Works Just Like On-Prem `-u osUserName`!)*
When starting `PostgresTune` in No-GUI mode, you can simply pass **`-u gcp`** (or `conn.sshUsername = gcp`), and DbxTune automatically resolves the Cloud SQL **Instance ID** and **GCP Project ID**:
* **Cloud SQL Instance ID is resolved automatically from:**
  1. The hostname in `-S` / the JDBC URL (e.g. `-S pg-orders-01.corp.internal:5432` → `pg-orders-01`), OR
  2. If `-S` is a raw IP address (e.g. `-S 10.20.30.40:5432`), it falls back to `-A <serverAlias>` (e.g. `-A pg-orders-01`)!
  3. If the DNS name in `-S` is **not** the instance ID (e.g. a Private Service Connect name), use `-s <project>:<instance>` (per server, e.g. in SERVER_LIST) or `conn.hostmon.cloud.project` + `conn.hostmon.cloud.instance`: both win over the name taken from `-S`. `-A` is then only the server's display name.
* **GCP Project ID is resolved automatically from:**
  1. The IAM database username (`-U dbxtune-monitor@<project-id>.iam` → `<project-id>`), OR
  2. The Service Account JSON key file (`-k /etc/dbxtune/gcp-dbxtune-sa.json`), OR
  3. The GCP Compute Engine VM Metadata Server (when running on a GCP VM) or `GOOGLE_CLOUD_PROJECT`!

```bash
# Example A: On a GCP VM (DNS hostname in -S, attached VM Service Account -> zero passwords, zero key files):
postgrestune.sh -n /path/to/conf -S pg-orders-01.internal:5432 -U dbxtune-monitor@my-prod-project.iam -u gcp

# Example B: Connecting via raw Private IP (-S 10.20.30.40:5432) where -A holds the Cloud SQL instance name:
postgrestune.sh -n /path/to/conf -S 10.20.30.40:5432 -A pg-orders-01 -U dbxtune-monitor@my-prod-project.iam -u gcp

# Example C: On an On-Premises VM (passing the Service Account JSON key file via -k):
postgrestune.sh -n /path/to/conf -S 10.20.30.40:5432 -A pg-orders-01 -U dbxtune-monitor@my-prod-project.iam -u gcp -k /etc/dbxtune/gcp-dbxtune-sa.json
```

---

### Option 2: Interactive GUI (`ConnectionDialog`)
1. **JDBC Tab (PostgreSQL SQL Connection):**
   * **URL:** `jdbc:postgresql://pg-orders-01.internal:5432/postgres` *(or IP address)*
   * **Username:** `dbxtune-monitor@<project-id>.iam` *(or `dbxtune` if using a SQL password)*
   * **Password:** *(leave empty for IAM DB Auth, or enter SQL password)*
2. **Host Monitor (SSH) Tab (Cloud Metrics & ErrorLog):**
   * Check **Monitor Host**.
   * **Username:** `gcp`
   * **Host:** Auto-filled from the JDBC URL (e.g. `pg-orders-01.internal`), or if your JDBC URL uses a raw IP address, enter `<instance-id>` (or `gcp://<project-id>:<region>:<instance-id>`).
   * **Password:** *(leave empty)*
   * **Key File:** *(leave empty on a GCP VM, or select `/etc/dbxtune/gcp-dbxtune-sa.json` on an On-Prem VM)*

---

### Option 3: Explicit `.conf` Properties (Alternative to CLI switches)

```ini
conn.dbmsUsername                   = dbxtune-monitor@my-prod-project.iam
conn.sshUsername                    = gcp
## Optional if not auto-detected from -S / -A / IAM username / GCP VM metadata:
#conn.hostmon.cloud.project          = my-prod-project
#conn.hostmon.cloud.instance         = pg-orders-01
#conn.hostmon.cloud.credentialsFile  = /etc/dbxtune/gcp-dbxtune-sa.json
## Optional: ONLY needed when '_Default' sink is disabled via an Org/Folder sink or uses a custom Log View name:
#conn.hostmon.cloud.logResourceNames = projects/my-log-project/locations/europe-north1/buckets/my-log-bucket/views/my-custom-view
```

---

## 4. Quick Verification Commands (Before Starting DbxTune)

### Option A: Built-in `dbxtune.sh gcpconntest` *(Recommended)*

DbxTune includes a standalone connectivity & diagnostics tool (`dbxtune.sh gcpconntest` / `dbxtune.bat gcpconntest`) that uses the **exact same switches and `.conf` properties** as the collector and verifies all three layers end-to-end:
1. **JDBC Connection:** Tests GCP IAM OAuth2 token login (or SQL password), prints `log_min_messages` / `log_error_verbosity` / `log_min_duration_statement`, runs optional `test.sql` (supports multiple statements, multiple `ResultSet`s, and non-`ResultSet` commands), and emits a harmless `RAISE LOG` + `RAISE WARNING` test marker so `postgres.log` is guaranteed to have a fresh entry.
2. **GCP Cloud Monitoring (Host Monitor):** Connects to `monitoring.googleapis.com` and prints region, instance tier, state, vCPUs, CPU%, memory quota, and storage quota.
3. **GCP Cloud Logging (`CmErrorLog`):** Fetches and prints the latest `N` Postgres errorlog entries (`--logRecords N`, default `10`), waits briefly for the freshly emitted JDBC marker to be ingested, progressively expands the search window (`1h` → `24h` → `7d` → `30d`) if `0` entries are returned, auto-detects centralized Log Router buckets/views when `_Default` is disabled, and runs root-cause diagnostics (checking Log Router sinks/exclusions, `logName`s, `database_id` mismatches, and visible buckets) if still empty.

```bash
# 1. Run with no arguments to print usage and a ready-to-copy example .props file:
dbxtune.sh gcpconntest

# 2. Test using the exact same CLI switches as in SERVER_LIST (on a GCP VM with attached SA):
dbxtune.sh gcpconntest \
  -S pg-orders-01.internal:5432 \
  -U dbxtune-monitor@my-sa-project.iam \
  -u gcp \
  -s my-db-project:pg-orders-01 \
  -A MY_SRV \
  --logRecords 10

# 2b. Optional: also dump all cloudsql.googleapis.com/* metric descriptors and live values on the instance:
dbxtune.sh gcpconntest \
  -u gcp \
  -s my-db-project:pg-orders-01 \
  --listMetrics

# 2c. Optional: inspect Cloud SQL Query Insights config, per-query hashes, and Cloud Trace spans:
dbxtune.sh gcpconntest \
  -S pg-orders-01.internal:5432 \
  -U dbxtune-monitor@my-sa-project.iam \
  -u gcp \
  -s my-db-project:pg-orders-01 \
  --listTraces

# 3. Test on an On-Premises VM (passing the Service Account JSON key file via -k):
dbxtune.sh gcpconntest \
  -S 10.20.30.40:5432 \
  -U dbxtune-monitor@my-sa-project.iam \
  -u gcp \
  -s my-db-project:pg-orders-01 \
  -k /etc/dbxtune/gcp-dbxtune-sa.json

# 4. Or pass a properties / collector .conf file (CLI switches override file properties):
dbxtune.sh gcpconntest /path/to/gcp-test.props
```

Optional test-only properties you can put in `gcp-test.props`:
```ini
# Run extra SQL checks (supports multiple statements, multiple ResultSets, and DO blocks):
test.sql                 = select current_user, pg_has_role('pg_monitor', 'member') as has_pg_monitor, version();
# Emit a harmless RAISE LOG/WARNING marker at JDBC connect to verify Cloud Logging ingestion (default: true):
test.errorlog.emitMarker = true
# Number of recent Postgres errorlog entries to fetch and print (default: 10):
test.errorlog.records    = 10
# Inspect Cloud SQL Query Insights settings, per-query hashes, and Cloud Trace v1 spans (default: false):
#test.trace.listTraces   = true
#test.trace.records      = 10
```

---

### Option B: Raw `curl` Checks (Without DbxTune Installed)

Your admin (or you) can also verify credentials, network access, and IAM permissions directly with `curl` on the collector VM:

```bash
# Obtain an OAuth2 Bearer token:
# - On a GCP Compute Engine VM (attached Service Account, no gcloud needed):
TOKEN=$(curl -s -H "Metadata-Flavor: Google" \
  "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token" \
  | sed -n 's/.*"access_token"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p')
# - Or using gcloud / GOOGLE_APPLICATION_CREDENTIALS:
# export GOOGLE_APPLICATION_CREDENTIALS=/etc/dbxtune/gcp-dbxtune-sa.json
# TOKEN=$(gcloud auth application-default print-access-token)

# 1. Verify Cloud Monitoring API access (should return timeSeries JSON, not 403):
curl -s -H "Authorization: Bearer ${TOKEN}" \
  "https://monitoring.googleapis.com/v3/projects/<PROJECT_ID>/timeSeries?filter=metric.type%3D%22cloudsql.googleapis.com%2Fdatabase%2Fcpu%2Futilization%22&interval.endTime=$(date -u +%Y-%m-%dT%H:%M:%SZ)&interval.startTime=$(date -u -d '10 minutes ago' +%Y-%m-%dT%H:%M:%SZ)" | head -n 25

# 2. Verify Cloud Logging API access (should return log entries JSON, not 403):
#    Note: If '_Default' sink is disabled and logs go to a central bucket view, replace
#    "projects/<PROJECT_ID>" in resourceNames with:
#    "projects/<CENTRAL_LOG_PROJECT>/locations/<REGION>/buckets/<CENTRAL_BUCKET>/views/cloudsql"
curl -s -X POST "https://logging.googleapis.com/v2/entries:list" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d "{
    \"resourceNames\": [\"projects/<PROJECT_ID>\"],
    \"filter\": \"resource.type=\\\"cloudsql_database\\\" AND resource.labels.database_id=\\\"<PROJECT_ID>:<INSTANCE_ID>\\\" AND logName=\\\"projects/<PROJECT_ID>/logs/cloudsql.googleapis.com%2Fpostgres.log\\\"\",
    \"pageSize\": 5,
    \"orderBy\": \"timestamp desc\"
  }" | head -n 30

# 3. Verify Cloud SQL Admin API access to the backup history (should return "items" with backup runs, not 403):
curl -s -H "Authorization: Bearer ${TOKEN}" \
  "https://sqladmin.googleapis.com/v1/projects/<PROJECT_ID>/instances/<INSTANCE_ID>/backupRuns?maxResults=5" | head -n 40
```
