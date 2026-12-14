# Databases, Redis & Workers

Konvey supports both **external managed databases** and **self-contained Docker databases** in the same Compose stack, plus optional **Redis** and **background workers**.

---

## Database Modes

### 1. Docker Database (`"mode": "docker"`)
Konvey generates a `db` service in `docker-compose.prod.yml` with:
- Persistent named volume (`<app>_dbdata`)
- Healthcheck (`pg_isready` for PostgreSQL, `mysqladmin ping` for MySQL)
- `depends_on: db: condition: service_healthy` on your app and workers
- No hardcoded passwords in YAML (interpolated from `.env` via `KONVEY_DB_*`)

```json
"database": {
  "mode": "docker",
  "engine": "postgres",
  "format": "uri",
  "name": "app",
  "user": "app",
  "password": "env:DB_PASSWORD"
}
```

### 2. Managed Database (`"mode": "managed"`)
Connects to an external database (DigitalOcean Managed PostgreSQL/MySQL, AWS RDS, Neon, Supabase):
- Automatically appends SSL parameters (`?sslmode=require` / `?sslMode=REQUIRED`)
- Runs a TCP reachability check during Preflight to catch missing Trusted Sources / firewall rules before deploying

```json
"database": {
  "mode": "managed",
  "engine": "postgres",
  "format": "jdbc",
  "host": "db-prod-do-user-0.k.db.ondigitalocean.com",
  "port": 25060,
  "name": "keshier",
  "user": "keshier",
  "password": "env:DB_PASSWORD",
  "envKeys": {
    "url": "KESHIER_DB_URL",
    "user": "KESHIER_DB_USER",
    "password": "KESHIER_DB_PASSWORD"
  }
}
```

### 3. Connection Formats (`database.format`)

| Format | Generated `.env` Variables | Best For |
| :--- | :--- | :--- |
| `uri` | `DATABASE_URL=postgresql://user:pass@host:port/db` | Django, Node.js (Prisma/Drizzle), Rails, Go, Rust |
| `split` | `DB_HOST`, `DB_PORT`, `DB_DATABASE`, `DB_USERNAME`, `DB_PASSWORD` | Laravel, Symfony, PHP |
| `jdbc` | `SPRING_DATASOURCE_URL=jdbc:postgresql://...`, `USERNAME`, `PASSWORD` | Spring Boot, Kotlin, Java |

---

## Redis

Enable Redis with a single flag:

```json
"services": {
  "redis": true
}
```

Konvey adds a `redis` container (`redis:7-alpine`) with a `redis-cli ping` healthcheck, wires `depends_on`, and injects `REDIS_HOST=redis`, `REDIS_PORT=6379`, and `REDIS_URL=redis://redis:6379` into `.env` (unless already overridden in `env`).

---

## Sidecar Workers

Add background workers (Laravel queues, schedulers, Celery workers, etc.) under `workers`:

```json
"workers": {
  "queue": "php artisan queue:work --tries=3",
  "scheduler": "php artisan schedule:work"
}
```

Each entry generates a `<app>-<name>` Compose service sharing your app's exact built image, `.env`, mounted secrets, and `depends_on` (`db` / `redis`).

---

## Post-Deploy Commands

Run migrations or cache warmups inside the newly started app container before the healthcheck runs:

```json
"deploy": {
  "postDeployCmd": "php artisan migrate --force && php artisan optimize"
}
```

If `postDeployCmd` exits non-zero and `autoRollback` is enabled, Konvey automatically rolls back to `<app>:previous`.
