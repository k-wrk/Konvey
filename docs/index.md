---
title: Konvey — Fast Native Docker Deployer over SSH
hide:
  - navigation
  - toc
---

<div class="knv-hero-split">
  <div class="knv-hero-left">
    <div class="knv-badge">v1.0.0 • Native Docker Deployer</div>
    <h1>Deploy any Docker app to <span class="knv-hero-accent">any VPS</span>.</h1>
    <p class="knv-subtitle">
      <strong>Konvey</strong> is a fast, native TUI &amp; CLI that ships Laravel, Django, Spring Boot, Node.js, and Go over SSH — with preflight checks, managed or Docker databases, Redis, workers, and automatic zero-downtime rollbacks.
    </p>
    <div class="knv-actions">
      <a class="knv-btn knv-btn-primary" href="get-started/quickstart/">Get Started →</a>
      <a class="knv-btn knv-btn-secondary" href="configuration/schema/">Configuration</a>
    </div>
    <div class="knv-hero-meta">
      <span>Single native binary</span>
      <span>Zero secret leaks</span>
      <span>Automatic rollbacks</span>
    </div>
  </div>

  <div class="knv-hero-code">
    <div class="knv-hero-code-bar">
      <span>konvey -c ./my-app.json</span>
      <span>LIVE SSH</span>
    </div>
    <pre><code><span class="knv-gold">konvey</span>  App: my-laravel  <span class="knv-dim">│</span>  Server: 146.190.1.10

<span class="knv-ok">✓</span> 1. Configuration   <span class="knv-ok">✓</span> Acquire lock &amp; prepare server
<span class="knv-ok">✓</span> 2. Preflight       <span class="knv-ok">✓</span> Sync source (git / archive / registry)
<span class="knv-ok">✓</span> 3. Review          <span class="knv-ok">✓</span> Stream .env (600) &amp; secrets via stdin
<span class="knv-gold">▸</span> 4. Execution       <span class="knv-ok">✓</span> Build &amp; tag → preDeployCmd (migrate)
<span class="knv-dim">○</span> 5. Summary         <span class="knv-ok">✓</span> docker compose up -d --no-build
                     <span class="knv-ok">✓</span> Healthcheck UP (4s) → Unlock

<span class="knv-gold">████████████████████████████</span>  100% — Deploy complete!</code></pre>
  </div>
</div>

### Install `konvey` in seconds

=== "macOS / Linux"

    ```bash
    curl -fsSL https://raw.githubusercontent.com/k-wrk/Konvey/main/install.sh | sh
    konvey --version
    ```

=== "From Source"

    ```bash
    git clone https://github.com/k-wrk/Konvey.git
    cd Konvey
    just install
    ```

---

<h2 class="knv-section-title">One JSON config. Any stack. Any server.</h2>
<p class="knv-section-desc">
  Compiled with Kotlin + TamboUI + GraalVM Native Image — zero runtime dependencies on your laptop, instant TUI startup, and headless <code>--ci</code> mode for GitHub Actions.
</p>

<div class="knv-grid">
  <a class="knv-card" href="guides/laravel/">
    <span class="knv-card-tag">PHP</span>
    <h3>Laravel</h3>
    <p>Docker Postgres/MySQL, split <code>DB_*</code> env keys, Redis, Queue &amp; Scheduler workers, <code>/up</code> healthcheck, and <code>artisan migrate</code>.</p>
  </a>

  <a class="knv-card" href="guides/django/">
    <span class="knv-card-tag">Python</span>
    <h3>Django</h3>
    <p><code>DATABASE_URL</code> URI format, Docker or managed Postgres, Redis, Celery worker, and <code>manage.py migrate</code>.</p>
  </a>

  <a class="knv-card" href="guides/spring-boot/">
    <span class="knv-card-tag">JVM</span>
    <h3>Spring Boot / Kotlin</h3>
    <p>Managed PostgreSQL (<code>jdbc</code>), Actuator readiness probes, automatic <code>/actuator/prometheus</code> blocking, and non-root file secrets.</p>
  </a>

  <a class="knv-card" href="guides/nodejs/">
    <span class="knv-card-tag">JavaScript</span>
    <h3>Node.js / Next.js</h3>
    <p>Prebuilt GHCR images with safe <code>docker login --password-stdin</code>, <code>DATABASE_URL</code>, and <code>prisma migrate deploy</code>.</p>
  </a>

  <a class="knv-card" href="configuration/security-secrets/">
    <span class="knv-card-tag">Security</span>
    <h3>Zero secret leaks</h3>
    <p>Resolves <code>env:</code> and <code>cmd:</code> secrets in memory and streams <code>.env</code> &amp; file secrets over SSH <code>stdin</code> with <code>umask 077</code>.</p>
  </a>

  <a class="knv-card" href="get-started/how-it-works/">
    <span class="knv-card-tag">Reliability</span>
    <h3>Automatic rollbacks</h3>
    <p>Tags <code>&lt;app&gt;:previous</code> before every deploy. If <code>postDeployCmd</code> or healthcheck fails, Konvey restores the previous container automatically.</p>
  </a>
</div>
