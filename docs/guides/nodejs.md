# Deploy Node.js / Next.js

Deploy a Node.js, Fastify, Express, or Next.js standalone Docker app — either built on the server from Git or pulled as a prebuilt image from GHCR.

---

## 1. Generate the Config

```bash
konvey --init my-web --stack node -y
```

### Example: Prebuilt GHCR Image + Prisma Migrations

```json title="my-web.json"
{
  "app": {
    "name": "my-web",
    "url": "https://web.example.com",
    "remoteDir": "/opt/my-web"
  },
  "server": {
    "host": "146.190.1.10",
    "user": "root",
    "port": 22,
    "sshKey": "~/.ssh/id_ed25519"
  },
  "container": {
    "bindIp": "10.110.0.10",
    "hostPort": 3000,
    "port": 3000,
    "memory": "1024M",
    "healthcheck": "/api/health"
  },
  "database": {
    "mode": "docker",
    "engine": "postgres",
    "format": "uri",
    "name": "my_web",
    "user": "web",
    "password": "env:DB_PASSWORD",
    "envKeys": {
      "url": "DATABASE_URL"
    }
  },
  "deploy": {
    "postDeployCmd": "npx prisma migrate deploy"
  },
  "registry": {
    "image": "ghcr.io/org/my-web:latest",
    "server": "ghcr.io",
    "user": "my-github-user",
    "password": "env:GHCR_TOKEN"
  },
  "env": {
    "NODE_ENV": "production"
  },
  "secrets": {}
}
```

---

## 2. Deploy

```bash
export DB_PASSWORD='strong-db-password'
export GHCR_TOKEN='ghp_...'
konvey -c ./my-web.json
```

When `registry.image` is set, Konvey skips Git clone/build on the Droplet, authenticates via `docker login --password-stdin` over SSH `stdin`, pulls the image, runs `npx prisma migrate deploy`, and validates `/api/health`.
