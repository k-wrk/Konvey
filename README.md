<p align="center">
  <img src="docs/assets/konvey-mascot.png" alt="Konvey Mascot" width="140" />
</p>

# Konvey

Fast, stack-agnostic native **TUI/CLI** for deploying Docker applications over SSH — with preflight checks, managed or Docker databases, Redis, sidecar workers, automatic rollback, and Nginx + Cloudflare automation.

- **Stack-agnostic:** Deploy **Laravel**, **Django**, **Spring Boot**, **Node.js / Next.js**, **Go**, or any app with a `Dockerfile`.
- **Single native binary:** Built with Kotlin + [TamboUI](https://tamboui.dev) + GraalVM Native Image.
- **Security first:** Secrets streamed over SSH `stdin` with `umask 077` (no local `/tmp` leaks), `env:` / `cmd:` secret resolution, and automatic profile sanitization.
- **Documentation:** [https://k-wrk.github.io/Konvey/](https://k-wrk.github.io/Konvey/)

## Quick Install

### Via curl (Recommended — macOS & Linux)

```bash
curl -fsSL https://raw.githubusercontent.com/k-wrk/Konvey/main/install.sh | sh
```

To upgrade later:

```bash
konvey upgrade
```

### From Source

```bash
git clone https://github.com/k-wrk/konvey.git
cd konvey
just install
```

## Quickstart

```bash
# Launch the interactive TUI wizard
konvey --init my-app

# Or generate a stack preset non-interactively
konvey --init my-laravel --stack laravel -y

# Run the deployment TUI (add --dry-run to simulate)
konvey -c ./my-app.json

# Run headlessly in CI/CD
konvey -c ./my-app.json --ci
```

## How It Works

![Konvey End-to-End Deploy Lifecycle](docs/assets/diagrams/deploy-flow.svg)

![Konvey Multi-Server Rolling Deploy and Nginx Blue/Green Zero-Downtime](docs/assets/diagrams/multi-server-zdt.svg)

## Documentation

| Section | Pages |
| :--- | :--- |
| **Get Started** | [Installation](docs/get-started/installation.md) · [Quickstart](docs/get-started/quickstart.md) · [How a Deploy Works](docs/get-started/how-it-works.md) · [Interactive Wizard](docs/get-started/wizard.md) |
| **Configuration** | [JSON Schema Reference](docs/configuration/schema.md) · [Databases, Redis & Workers](docs/configuration/databases-services.md) · [Security & Secrets](docs/configuration/security-secrets.md) |
| **Guides** | [Laravel](docs/guides/laravel.md) · [Django](docs/guides/django.md) · [Spring Boot](docs/guides/spring-boot.md) · [Node.js](docs/guides/nodejs.md) · [Nginx + Cloudflare](docs/guides/nginx-cloudflare.md) · [CI/CD](docs/guides/ci-cd.md) · [DigitalOcean](docs/guides/digitalocean.md) |
| **CLI & TUI** | [Commands Reference](docs/cli/commands.md) · [TUI Keyboard Shortcuts](docs/cli/tui-shortcuts.md) |
