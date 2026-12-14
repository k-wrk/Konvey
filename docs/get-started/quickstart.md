# Quickstart

Go from zero to a live, healthchecked Docker deployment over SSH in under 3 minutes.

---

## 1. Create Your Config File

Launch the interactive TUI wizard:

```bash
konvey --init my-app
```

Or generate a stack preset non-interactively:

=== "Generic (Docker Postgres)"

    ```bash
    konvey --init my-app -y
    ```

=== "Laravel"

    ```bash
    konvey --init my-laravel --stack laravel -y
    ```

=== "Django"

    ```bash
    konvey --init my-django --stack django -y
    ```

=== "Spring Boot"

    ```bash
    konvey --init my-spring --stack spring -y
    ```

=== "Node.js / Next.js"

    ```bash
    konvey --init my-node --stack node -y
    ```

---

## 2. Fill In Your Server IP & Secrets

Open `./my-app.json` and set `server.host` (your VPS IP or hostname) and `source.repo` (or `registry.image`).

Store passwords via `env:` or `cmd:` references so secrets stay out of Git:

```json
"database": {
  "mode": "docker",
  "engine": "postgres",
  "format": "uri",
  "name": "my_app",
  "user": "my_app",
  "password": "env:DB_PASSWORD",
  "envKeys": {
    "url": "DATABASE_URL"
  }
}
```

---

## 3. Dry-Run First (Optional)

Simulate every SSH command without modifying the remote server:

```bash
konvey -c ./my-app.json --dry-run
```

---

## 4. Deploy

Run the interactive TUI:

```bash
DB_PASSWORD='strong-password' konvey -c ./my-app.json
```

Konvey guides you through 5 stages:

1. **Configuration** — review fields, edit `env`/`secrets` (`e`), save (`s`), advance (`n`).
2. **Preflight** — verifies SSH, Docker/Compose, RAM/Swap, host port, VPC bind IP, and external DB TCP connectivity (when using `mode: "managed"`).
3. **Review** — inspect generated `docker-compose.prod.yml`, masked `.env`, and Nginx snippet.
4. **Execution** — acquires a remote deploy lock, prepares the host (non-root aware), syncs source (`git`, `local-archive`, or prebuilt image), uploads files via SSH `stdin` (`umask 077`), tags `:previous` and `:<releaseId>`, runs `deploy.preDeployCmd` before swapping containers, starts Compose (or Blue/Green slots), runs `deploy.postDeployCmd`, polls your HTTP or Docker healthcheck (auto-rolling back on failure), prunes old tags, writes `.konvey-audit.log`, and releases the lock.
5. **Summary** — displays step timings, local/public health URLs, and the ready-to-use Nginx reverse proxy config.

![Konvey End-to-End Deploy Lifecycle](../assets/diagrams/deploy-flow.svg){ .konvey-diagram }

---

## 5. Day-2 Operations

```bash
konvey status -c ./my-app.json
konvey logs -c ./my-app.json --tail 100 -f
konvey releases -c ./my-app.json
konvey rollback -c ./my-app.json --to <release-tag>
konvey exec -c ./my-app.json -- php artisan migrate:status
konvey shell -c ./my-app.json
konvey lock status -c ./my-app.json
konvey audit -c ./my-app.json
konvey prune -c ./my-app.json --all
```
