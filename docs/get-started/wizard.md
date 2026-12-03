# Interactive Wizard (`--init`)

`konvey --init` launches a **TamboUI** visual wizard that generates a clean, grouped deployment JSON tailored to your stack.

```bash
# Interactive TUI wizard (saves as my-app.json)
konvey --init my-app

# Without a filename (saves as <app.name>.json)
konvey --init
```

---

## Stack Presets

Choosing a stack in Step 1 automatically populates sensible defaults:

| Stack | Default Port | Healthcheck | DB Format | Default `postDeployCmd` | Suggested Worker |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Spring Boot / Kotlin / Java** | `8080` | `/actuator/health` | `jdbc` | *(none — Flyway on boot)* | — |
| **Laravel (PHP)** | `8000` | `/up` | `split` | `php artisan migrate --force && php artisan optimize` | `queue` (`php artisan queue:work --tries=3`) |
| **Django (Python)** | `8000` | `/health` | `uri` | `python manage.py migrate --noinput` | `celery` (`celery -A config worker -l info`) |
| **Node.js / Next.js** | `3000` | `/health` | `uri` | *(optional)* | — |
| **Go / Generic** | `8080` | `/health` | `uri` | — | — |

---

## Wizard Steps

1. **1. Stack** — pick your preset with `↑/↓` (`j/k`) and press `Enter` or `n`.
2. **2. App & Source** — set app name, public URL, remote directory, and toggle between **Git repository** or **Prebuilt Docker image**.
3. **3. Server** — set SSH host/IP, user, key path, host bind IP, container/host ports, and healthcheck path.
4. **4. Database & Extras** — cycle database mode (`docker` / `managed` / `none`), engine (`postgres` / `mysql`), format (`jdbc` / `uri` / `split`), toggle **Redis**, toggle **Worker**, and customize **Post-deploy command**.
5. **5. Review & Save** — inspect the exact formatted JSON with line numbers (`↑/↓`, `u/d`) and press `Enter` or `s` to write the file.

---

## Non-Interactive Mode (`-y` + `--stack`)

Skip the TUI completely in scripts or quick setups:

```bash
# Generic template (Docker Postgres, DATABASE_URL, /health)
konvey --init my-app -y

# Stack-specific template
konvey --init my-api --stack laravel -y
konvey --init my-api --stack django -y
konvey --init my-api --stack spring -y
konvey --init my-api --stack node -y
```
