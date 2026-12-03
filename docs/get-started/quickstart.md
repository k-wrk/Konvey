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
4. **Execution** — installs Docker/swap if needed, syncs Git (or pulls image), uploads files via SSH `stdin` (`umask 077`), tags `:previous`, runs `docker compose up -d --build`, executes `deploy.postDeployCmd`, and polls your healthcheck endpoint (auto-rolling back on failure).
5. **Summary** — displays local/public health URLs and the ready-to-use Nginx reverse proxy config.

---

## 5. Day-2 Operations

```bash
konvey status -c ./my-app.json
konvey logs -c ./my-app.json --tail 100 -f
konvey rollback -c ./my-app.json
konvey prune -c ./my-app.json --all
```
