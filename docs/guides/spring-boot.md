# Deploy Spring Boot / Kotlin

Deploy a Spring Boot / Kotlin JVM application with a managed PostgreSQL database (`jdbc` format), Actuator health probes, and mounted file secrets.

---

## 1. Generate the Config

```bash
konvey --init my-spring --stack spring -y
```

```json title="my-spring.json"
{
  "app": {
    "name": "my-spring",
    "url": "https://api.example.com",
    "remoteDir": "/opt/my-spring"
  },
  "source": {
    "repo": "https://github.com/org/my-spring.git",
    "branch": "main"
  },
  "server": {
    "host": "146.190.1.10",
    "user": "root",
    "port": 22,
    "sshKey": "~/.ssh/id_ed25519"
  },
  "container": {
    "bindIp": "10.110.0.10",
    "hostPort": 8080,
    "port": 8080,
    "memory": "1536M",
    "healthcheck": "/actuator/health",
    "readiness": "/actuator/health/readiness"
  },
  "database": {
    "mode": "managed",
    "engine": "postgres",
    "format": "jdbc",
    "host": "db-prod-do-user-0.k.db.ondigitalocean.com",
    "port": 25060,
    "name": "app",
    "user": "app",
    "password": "env:DB_PASSWORD",
    "envKeys": {
      "url": "SPRING_DATASOURCE_URL",
      "user": "SPRING_DATASOURCE_USERNAME",
      "password": "SPRING_DATASOURCE_PASSWORD"
    }
  },
  "env": {
    "SPRING_PROFILES_ACTIVE": "production"
  },
  "secrets": {
    "STRIPE_API_KEY": "env:STRIPE_API_KEY"
  }
}
```

---

## 2. Highlights for Spring Boot

- **Automatic Prometheus protection:** When `container.healthcheck` starts with `/actuator`, Konvey's Nginx snippet automatically blocks external access to `/actuator/prometheus` (`403 Forbidden`).
- **Non-root JVM containers:** File secrets in `secrets` are uploaded with `chmod 444` inside a `chmod 700` directory, so non-root `USER app` containers can read `/run/secrets/*` safely.
- **Managed DB Preflight:** Konvey verifies TCP connectivity to `database.host:port` before building, catching missing Trusted Sources early.
