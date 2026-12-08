# How a Deploy Works

Konvey is **agentless**: there is no daemon, control plane, or Kubernetes cluster to maintain on your server. Your laptop or CI runner orchestrates every step directly over SSH using standard Docker and Docker Compose commands.

![Konvey End-to-End Deploy Lifecycle](../assets/diagrams/deploy-flow.svg){ .konvey-diagram }

---

## Step-by-Step Lifecycle

### 0. Preflight Checks
Before touching anything on the remote host, Konvey validates every configured server:
- **SSH connectivity** and remote OS check.
- **Docker & Compose availability** — and when using a non-root user (e.g., `deploy`), verifies access to the Docker daemon (`docker info`) so permission issues fail early with clear instructions.
- **Directory permissions** — confirms `app.remoteDir` (or its parent directory) is writable by the SSH user.
- **RAM / Swap**, **host port**, **VPC `bindIp` interface**, and **Managed DB TCP reachability** (when `database.mode: "managed"`).

### 1. Remote Deploy Lock (`.konvey.lock`)
Konvey creates an atomic lock directory at `<remoteDir>/.konvey.lock` recording who started the deploy and when.
- Concurrent deploys fail fast with the active lock holder's identity (or wait when `--lock-wait` is passed).
- The lock is **always released** in a `finally` block — even if a step fails.
- If an SSH connection drops unexpectedly, you can inspect or clear the lock with `konvey lock status` and `konvey lock release`.

### 2. Prepare Server
- When running as `root`, Konvey installs Docker if missing and provisions a 2 GB `/swapfile` when total RAM + Swap is below 2 GB.
- When running as a **non-root user** (e.g., `deploy` in the `docker` group), Konvey skips root-only system setup and simply ensures `<remoteDir>` and `<remoteDir>/secrets` (`chmod 700`) exist.

### 3. Source Sync
Konvey supports three source strategies so you can pick what fits your workflow:

| Strategy | How it works | Best for |
| :--- | :--- | :--- |
| **`local-archive`** | Runs `git archive --format=tar <branch>[:<subDirectory>]` on your machine and streams the archive over SSH `stdin`. | Private repos & **monorepos** — **zero Git credentials on the server** and only the target subfolder is sent. |
| **`git`** *(default)* | Clones or pulls on the server. Supports `source.depth` (shallow clone) and `source.subDirectory` (sparse checkout). | Standard repos with a deploy key on the host. |
| **`registry.image`** | Skips source sync completely and pulls a prebuilt image (with `docker login --password-stdin`). | CI pipelines that build and push to GHCR / Docker Hub / ECR. |

### 4. Upload Config, `.env` & Secrets
- If `deploy.composeFile` is omitted, Konvey generates and uploads `docker-compose.prod.yml`. If `deploy.composeFile` is set, Konvey uses the file from your repository as-is.
- Local `envFile` (if configured) is merged with the JSON `env` block (JSON values take precedence), and all `env:` / `cmd:` references (including `1Password` via `cmd:op read ...`) are resolved **in memory only**.
- `.env` (`chmod 600`) and file secrets (`chmod 444` inside `secrets/` `700`) are streamed directly over SSH `stdin` with `umask 077` — never touching local `/tmp`.
- Set `deploy.manageEnv: false` to leave an existing remote `.env` untouched.

### 5. Build / Pull & Release Tagging
- Before building or pulling, Konvey tags the currently running image as `<app>:previous`.
- Runs `docker compose build [--pull]` (or `docker compose pull` for prebuilt images) **separately** from `up`.
- Tags the newly built image with a unique timestamp release tag (`<app>:<releaseId>`), keeping the last `deploy.keepReleases` (default: `5`) versions on disk so you can roll back multiple releases via `konvey rollback --to <tag>` without rebuilding.

### 6. Pre-Deploy Hook (`deploy.preDeployCmd`)
- Runs **after** the new image is built and **before** any running container is stopped, using `docker compose run --rm --no-deps <service> sh -c <cmd>`.
- Ideal for database migrations (`php artisan migrate --force`, `python manage.py migrate`, `prisma migrate deploy`).
- **Safe abort:** If `preDeployCmd` exits non-zero, Konvey restores the `:latest` tag from `:previous` and aborts **without touching the live containers**.

### 7. Container Swap & Post-Deploy Hook
- Starts the updated stack with `docker compose up -d --no-build` (or boots the inactive slot in `nginx-blue-green` mode).
- If `deploy.postDeployCmd` is set, runs it inside the new container via `docker compose exec -T`.

### 8. Healthcheck & Automatic Rollback
Konvey polls the new container until healthy:
- **`healthcheckMode: "http"`** *(default)*: polls `http://<bindIp>:<hostPort><healthcheck>` with configurable `healthcheckExpect` (e.g., `[200, 301]`), `healthcheckFollowRedirects`, and `healthcheckHostHeader`.
- **`healthcheckMode: "docker"`**: waits for the container's own Dockerfile `HEALTHCHECK` to report `healthy` (ideal for FrankenPHP/Caddy setups where HTTP redirects to HTTPS).

If the container crashes (`exited`/`dead`/`restarting`), `postDeployCmd` fails, or the healthcheck times out, Konvey prints the last 40 container log lines and — when `deploy.autoRollback: true` — **automatically restores `:previous`**.

### 9. Finalize, Prune & Audit Log
- Removes release tags older than `deploy.keepReleases` (preserving `:latest` and `:previous`).
- When `deploy.pruneImages: true`, runs `docker image prune -f` to remove dangling images — **this never deletes your Docker build cache**.
- Optional `deploy.pruneBuildCache` (`"never"`, `"always"`, or `{"diskAbove": 80, "keep": "15GB"}`) prunes build cache only when disk usage crosses your threshold.
- Appends a timestamped entry to `<remoteDir>/.konvey-audit.log` (viewable with `konvey audit`), optionally prints a `docker events` timeline (`--trace`), and releases `.konvey.lock`.

---

## Multi-Server & Zero-Downtime

![Konvey Multi-Server Rolling Deploy and Nginx Blue/Green Zero-Downtime](../assets/diagrams/multi-server-zdt.svg){ .konvey-diagram }

### Multi-Server Rolling Deploys (`servers: [...]`)
- Define multiple hosts under `servers` instead of a single `server`.
- Konvey runs preflight on **all hosts** first, then deploys **one host at a time** (rolling).
- The **first host in `servers` is the Primary**: `deploy.preDeployCmd` executes **only once** on the Primary and is automatically skipped on secondary hosts.
- If any host fails, Konvey halts the rollout immediately so remaining servers stay unaffected.
- Use `--host <ip>` on Day-2 commands (`status`, `logs`, `releases`, `rollback`, `audit`, `exec`, `lock`) to target a single server.

### Nginx Blue/Green Zero-Downtime (`deploy.zeroDowntime: "nginx-blue-green"`)
1. Konvey detects which local slot is currently serving traffic (`<service>_blue` on `hostPort` or `<service>_green` on `greenHostPort`).
2. Boots the new release in the **inactive slot** while the active slot continues serving 100% of live traffic.
3. Polls the healthcheck on the new slot. If it fails, the new slot is removed and the active slot is never disturbed.
4. Once healthy, `NginxProxyManager` updates the upstream port, validates with `nginx -t`, reloads Nginx seamlessly, and removes the old slot container.
