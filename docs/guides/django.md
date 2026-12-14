# Deploy Django

Deploy a Django application with `DATABASE_URL` (`uri` format), Docker or managed PostgreSQL, Redis, Celery worker, and automatic migrations.

---

## 1. Generate the Config

```bash
konvey --init my-django --stack django -y
```

```json title="my-django.json"
{
  "app": {
    "name": "my-django",
    "url": "https://api.example.com",
    "remoteDir": "/opt/my-django"
  },
  "source": {
    "repo": "https://github.com/org/my-django.git",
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
    "hostPort": 8082,
    "port": 8000,
    "memory": "1024M",
    "healthcheck": "/health"
  },
  "database": {
    "mode": "docker",
    "engine": "postgres",
    "format": "uri",
    "name": "my_django",
    "user": "django",
    "password": "env:DB_PASSWORD",
    "envKeys": {
      "url": "DATABASE_URL"
    }
  },
  "services": {
    "redis": true
  },
  "workers": {
    "celery": "celery -A config worker -l info"
  },
  "deploy": {
    "postDeployCmd": "python manage.py migrate --noinput && python manage.py collectstatic --noinput"
  },
  "env": {
    "DJANGO_SETTINGS_MODULE": "config.settings",
    "SECRET_KEY": "env:DJANGO_SECRET_KEY",
    "ALLOWED_HOSTS": "api.example.com"
  },
  "secrets": {}
}
```

---

## 2. Deploy

```bash
export DB_PASSWORD='strong-db-password'
export DJANGO_SECRET_KEY='your-django-secret-key'
konvey -c ./my-django.json
```

!!! tip "Using `dj-database-url`"
    Konvey injects `DATABASE_URL=postgresql://django:...@db:5432/my_django` directly into `.env` (or with `?sslmode=require` when using `mode: "managed"`), which works out of the box with `dj-database-url`.
