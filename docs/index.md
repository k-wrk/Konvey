---
title: Konvey — Fast Native Docker Deployer over SSH
hide:
  - navigation
  - toc
---

<div class="konvey-landing" markdown>

<div class="konvey-hero-center" markdown>
<img src="assets/konvey-mascot.png" alt="Konvey Mascot" class="konvey-mascot" />

<h1 class="konvey-hero-title">Deploy any Docker app to any VPS.</h1>

<p class="konvey-hero-subtitle">
Konvey is a fast, native TUI &amp; CLI that ships <strong>Laravel</strong>, <strong>Django</strong>, <strong>Spring Boot</strong>, <strong>Node.js</strong>, and <strong>Go</strong> over SSH — with preflight checks, managed or Docker databases, Redis, workers, and automatic rollbacks.
</p>

<div class="konvey-install-box" markdown>
```bash
git clone https://github.com/k-wrk/konvey.git && cd konvey && just install
```
</div>

<div class="konvey-cta-row" markdown>
[Get Started →](get-started/quickstart.md){ .md-button .md-button--primary }
[Read the Docs](configuration/schema.md){ .md-button }
[GitHub](https://github.com/k-wrk/Konvey){ .md-button }
</div>
</div>

---

<div class="konvey-terminal" markdown>
<div class="konvey-terminal__bar">
  <span class="konvey-dot konvey-dot--red"></span>
  <span class="konvey-dot konvey-dot--yellow"></span>
  <span class="konvey-dot konvey-dot--green"></span>
  <span class="konvey-terminal__title">konvey -c ./my-app.json</span>
</div>

```text
  konvey   [LIVE SSH]   App: my-laravel  │  Server: 146.190.1.10

  ✓ 1. Configuration      ✓ Prepare server (Docker & 2GB Swap)
  ✓ 2. Preflight          ✓ Sync Git branch main
  ✓ 3. Review             ✓ Stream .env (600) & secrets (444) via SSH stdin
  ▸ 4. Execution          ✓ docker compose up -d --build (app + db + redis + queue)
  ○ 5. Summary            ✓ Post-deploy: php artisan migrate --force
                          ✓ Healthcheck HTTP 200 on /up (4s)

  ██████████████████████████████████████████████  100% — Deploy complete!
```
</div>

---

<h2 class="konvey-section-title">Built for every stack</h2>

<div class="grid cards" markdown>

-   :lucide-flame: **Laravel**

    ---

    Docker Postgres/MySQL, split `DB_*` env keys, Redis, Queue & Scheduler workers, `/up` healthcheck, and `artisan migrate`.

    [Laravel Guide →](guides/laravel.md)

-   :lucide-cpu: **Django**

    ---

    `DATABASE_URL` URI format, Docker or managed Postgres, Redis, Celery worker, and `manage.py migrate`.

    [Django Guide →](guides/django.md)

-   :lucide-leaf: **Spring Boot / Kotlin**

    ---

    Managed PostgreSQL (`jdbc`), Actuator readiness probes, automatic `/actuator/prometheus` blocking, and non-root file secrets.

    [Spring Boot Guide →](guides/spring-boot.md)

-   :lucide-globe: **Node.js / Next.js**

    ---

    Prebuilt GHCR images with safe `docker login --password-stdin`, `DATABASE_URL`, and `prisma migrate deploy`.

    [Node.js Guide →](guides/nodejs.md)

</div>

---

<h2 class="konvey-section-title">Why Konvey?</h2>

<div class="grid cards" markdown>

-   :lucide-zap: **Single Native Binary**

    ---

    Compiled with GraalVM Native Image. Zero runtime dependencies on your laptop, instant startup, Ratatui-style TUI powered by TamboUI.

-   :lucide-shield-check: **Zero Secret Leaks**

    ---

    Resolves `env:` and `cmd:` secrets in memory and streams `.env` & file secrets over SSH `stdin` with `umask 077` — never touching local `/tmp`.

-   :lucide-rotate-ccw: **Automatic Rollbacks**

    ---

    Tags `<app>:previous` before every deploy. If `postDeployCmd` or healthcheck polling fails, Konvey restores the previous container automatically.

-   :lucide-wand-sparkles: **Interactive `--init` Wizard**

    ---

    Run `konvey --init my-app` to pick a stack preset, configure your server, database, Redis, and workers, and preview the exact JSON before saving.

</div>

</div>
