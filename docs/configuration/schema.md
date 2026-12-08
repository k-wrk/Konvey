# JSON Schema Reference

Konvey uses a clean, grouped JSON configuration file. Optional blocks (`services`, `workers`, `deploy`, `registry`, `proxy`, `digitalOcean`) can be omitted when unused.

```json title="app.json"
{
  "app": {
    "name": "my-app",
    "url": "https://app.example.com",
    "remoteDir": "/opt/my-app"
  },
  "source": {
    "repo": "https://github.com/org/my-app.git",
    "branch": "main"
  },
  "server": {
    "host": "146.190.1.10",
    "user": "root",
    "port": 22,
    "sshKey": "~/.ssh/id_ed25519"
  },
  "container": {
    "bindIp": "0.0.0.0",
    "hostPort": 8080,
    "port": 8080,
    "memory": "1024M",
    "healthcheck": "/health"
  },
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
  },
  "services": {
    "redis": true
  },
  "workers": {
    "queue": "php artisan queue:work --tries=3"
  },
  "deploy": {
    "autoRollback": true,
    "pruneImages": true,
    "postDeployCmd": "php artisan migrate --force"
  },
  "env": {},
  "secrets": {}
}
```

---

## Sections

### `app`
| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `name` | string | `"my-app"` | Docker service and container name (`a-zA-Z0-9._-`). |
| `profile` | string | *(omitted)* | Optional profile name if different from `app.name`. |
| `url` | string | `""` | Public HTTPS URL behind Nginx + Cloudflare (used for Nginx snippet and post-deploy check). |
| `remoteDir` | string | `"/opt/<name>"` | Target directory on the remote server. |

### `source` *(required unless `registry.image` is set)*
| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `repo` | string | `""` | Git repository URL cloned/pulled on the server (not required when `strategy: "local-archive"`). |
| `branch` | string | `"main"` | Git branch or ref to deploy. |
| `strategy` | string | `"git"` | `"git"` (clone/pull on server) or `"local-archive"` (runs `git archive` locally and streams over SSH — zero Git credentials on the server). |
| `subDirectory` | string | `""` | Monorepo subdirectory to deploy (e.g., `"yeye"`). Works with both `"local-archive"` and `"git"` (sparse-checkout). |
| `depth` | int | *(omitted)* | Optional shallow clone depth (e.g., `1`) for `strategy: "git"`. |

### `server` & `servers`
Use `server` for a single host, or `servers` (array of server objects) for rolling multi-server deploys. In multi-server mode, the **first server is the Primary** (`preDeployCmd` runs only once on the Primary).

| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `host` | string | `""` | Droplet/VPS IP or hostname (`a-zA-Z0-9._:-`). |
| `user` | string | `"root"` | SSH username. Non-root users (e.g., `deploy` in the `docker` group) are supported; preflight validates Docker socket access and `remoteDir` write permissions. |
| `port` | int | `22` | SSH port. |
| `sshKey` | string | `"~/.ssh/id_ed25519"` | Local SSH private key path (leave empty to rely on `~/.ssh/config` / `ssh-agent`). |

### `container`
| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `bindIp` | string | `"0.0.0.0"` | Host interface IP (`<bindIp>:<hostPort>:<port>`). Use your VPC Private IP when Nginx connects over a private network. |
| `hostPort` | int | `8080` | Port exposed on the host. |
| `greenHostPort` | int | `hostPort + 1` | Secondary port used when `deploy.zeroDowntime: "nginx-blue-green"`. |
| `port` | int | `8080` | Port listening inside the container. |
| `memory` | string | `"1024M"` | Docker Compose memory limit (e.g., `512M`, `1536M`). |
| `healthcheck` | string | `"/health"` | HTTP endpoint polled by Konvey. |
| `readiness` | string | *(optional)* | Container Docker healthcheck path if different from `healthcheck`. |
| `healthcheckMode` | string | `"http"` | `"http"` (polls `curl`) or `"docker"` (waits for Dockerfile `HEALTHCHECK` status `healthy`). |
| `healthcheckExpect` | int[] | *(2xx)* | Custom accepted HTTP status codes (e.g., `[200, 301]` for Caddy HTTP→HTTPS redirects). |
| `healthcheckFollowRedirects` | boolean | `false` | Follow HTTP redirects (`curl -L`) during HTTP healthcheck. |
| `healthcheckHostHeader` | string | `""` | Send a custom `Host` header during HTTP healthcheck. |

### `database` *(optional)*
| Field | Type | Default | Description |
| :--- | :--- | :--- | :--- |
| `mode` | string | `"none"` | `"docker"` (runs container + volume), `"managed"` (external DB with SSL), or `"none"`. |
| `engine` | string | `"postgres"` | `"postgres"` or `"mysql"`. |
| `image` | string | *(auto)* | Custom Docker image when `mode: "docker"` (defaults to `postgres:17-alpine` or `mysql:8.4`). |
| `format` | string | `"uri"` | `"uri"` (`DATABASE_URL`), `"jdbc"` (`jdbc:postgresql://...`), or `"split"` (`DB_HOST`/`DB_PORT`/etc.). |
| `host` / `port` | string / int | *(auto)* | External host/port when `mode: "managed"`. Automatically `"db"` + `5432`/`3306` in Docker mode. |
| `name` / `user` / `password` | string | — | Database credentials (`password` supports `env:` / `cmd:`). |
| `envKeys` | object | *(auto)* | Custom env var names (`url`, `host`, `port`, `name`, `user`, `password`). |

### `services` & `workers` *(optional)*
| Field | Type | Description |
| :--- | :--- | :--- |
| `services.redis` | boolean | Adds a `redis` container with healthcheck and injects `REDIS_HOST`, `REDIS_PORT`, and `REDIS_URL`. |
| `services.redisImage` | string | Custom Redis image (default: `redis:7-alpine`). |
| `workers` | map | Map of `<workerName>: "<shell command>"`. Each entry creates a sidecar container `<app>-<workerName>` sharing the app image, `.env`, secrets, and `depends_on`. |
| `aliases` | map | Optional CLI shortcuts (e.g., `"artisan": "php artisan"`) executed inside the running container via `konvey <alias> [args...]`. |

### `envFile`, `env` & `secrets`
| Field | Type | Description |
| :--- | :--- | :--- |
| `envFile` | string | Optional local `.env` file path (relative to config JSON or absolute) loaded and merged with `env` (JSON `env` keys take precedence; both resolve `env:`/`cmd:`). |
| `env` | map | Key-value environment variables written to `.env` (`chmod 600`). Values support `env:` and `cmd:`. Set `deploy.manageEnv: false` to preserve an existing remote `.env`. |
| `secrets` | map | File secrets uploaded to `./secrets/<key>` (`chmod 444` inside `secrets/` `700`). In generated Compose files they are mounted at `/run/secrets/<key>`. When using a custom `deploy.composeFile`, you can bind-mount `./secrets/<key>` to any container path you need (e.g., Vector credentials). |

### `deploy`, `registry`, `proxy`, `digitalOcean` *(optional)*
| Section | Fields |
| :--- | :--- |
| `deploy` | `autoRollback` (`true`), `pruneImages` (`true` — runs `docker image prune -f` and **never** removes build cache), `pruneBuildCache` (`"never"`, `"always"`, or `{"diskAbove": 80, "keep": "15GB"}`), `keepReleases` (`5` — keeps the last N tagged Docker images for `konvey rollback --to <tag>`), `pullBaseImages` (`false`), `serviceName` (Compose service name when using a custom `composeFile`, defaults to `app.name`), `preDeployCmd` (runs via `docker compose run --rm --no-deps` **after** build and **before** `up` — aborts without touching running containers on failure), `postDeployCmd` (runs via `docker compose exec` after `up`), `composeFile`, `manageEnv` (`true`), `zeroDowntime` (`"none"` or `"nginx-blue-green"`), `traceEvents` (`false`). |
| `registry` | `image`, `server`, `user`, `password` (`env:`/`cmd:`) — skips Git clone/build and pulls a prebuilt image. |
| `proxy` | `host`, `user`, `port`, `sshKey`, `sitesAvailableDir`, `sitesEnabledDir`, `sslCert`, `sslKey` — used by `konvey sync-nginx`. |
| `digitalOcean` | `databaseClusterId` — used by `konvey do-sync` to manage VPC peering and Trusted Sources. |
