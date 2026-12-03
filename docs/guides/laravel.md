# Deploy Laravel

Deploy a Laravel 11+ application with Docker PostgreSQL (or MySQL), Redis, Queue & Scheduler workers, and automatic migrations.

---

## 1. Generate the Config

```bash
konvey --init my-laravel --stack laravel -y
```

Or review/customize `my-laravel.json`:

```json title="my-laravel.json"
{
  "app": {
    "name": "my-laravel",
    "url": "https://app.example.com",
    "remoteDir": "/opt/my-laravel"
  },
  "source": {
    "repo": "https://github.com/org/my-laravel.git",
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
    "hostPort": 8081,
    "port": 8000,
    "memory": "1024M",
    "healthcheck": "/up"
  },
  "database": {
    "mode": "docker",
    "engine": "postgres",
    "format": "split",
    "name": "my_laravel",
    "user": "laravel",
    "password": "env:DB_PASSWORD",
    "envKeys": {
      "host": "DB_HOST",
      "port": "DB_PORT",
      "name": "DB_DATABASE",
      "user": "DB_USERNAME",
      "password": "DB_PASSWORD"
    }
  },
  "services": {
    "redis": true
  },
  "workers": {
    "queue": "php artisan queue:work --tries=3 --timeout=90",
    "scheduler": "php artisan schedule:work"
  },
  "deploy": {
    "postDeployCmd": "php artisan migrate --force && php artisan optimize"
  },
  "env": {
    "APP_ENV": "production",
    "APP_DEBUG": "false",
    "APP_URL": "https://app.example.com",
    "APP_KEY": "env:LARAVEL_APP_KEY",
    "DB_CONNECTION": "pgsql",
    "CACHE_STORE": "redis",
    "QUEUE_CONNECTION": "redis",
    "SESSION_DRIVER": "redis"
  },
  "secrets": {}
}
```

---

## 2. Deploy

```bash
export DB_PASSWORD='strong-db-password'
export LARAVEL_APP_KEY='base64:...'
konvey -c ./my-laravel.json
```

Konvey automatically:
1. Starts `db` (`postgres:17-alpine` with persistent volume) and `redis` (`redis:7-alpine`).
2. Builds and starts `my-laravel`, `my-laravel-queue`, and `my-laravel-scheduler`.
3. Runs `php artisan migrate --force && php artisan optimize` inside the app container.
4. Verifies HTTP `200` on Laravel's built-in `/up` healthcheck endpoint.
