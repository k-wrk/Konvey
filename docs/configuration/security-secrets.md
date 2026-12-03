# Security & Secrets

Konvey is designed so production credentials **never need to be committed to Git**, never touch local `/tmp`, and never appear in remote process lists (`ps aux`).

---

## 1. Secret References (`env:` and `cmd:`)

In `database.password`, `registry.password`, `env`, and `secrets`, use dynamic references resolved in memory right before deployment:

- **`env:VAR_NAME`** — reads from a local environment variable on the machine running Konvey.
- **`cmd:<command>`** — executes a local secret manager CLI (15s timeout), such as 1Password CLI (`op read`), AWS Secrets Manager, Vault, or macOS Keychain.

```json
"database": {
  "password": "cmd:op read op://Prod/MyApp/db_password"
},
"secrets": {
  "STRIPE_API_KEY": "env:STRIPE_API_KEY"
}
```

!!! warning "Treat Konvey JSON files as trusted code"
    Because `cmd:` runs locally and `deploy.postDeployCmd` runs on the remote server, only run Konvey with JSON config files you own and trust.

---

## 2. Atomic Upload via SSH `stdin` (`umask 077`)

Konvey never writes `.env` or secret files to local `/tmp` and never uploads secrets with `scp`. Instead, it streams file contents directly over SSH `stdin`:

```sh
umask 077 && cat > '/opt/my-app/.env' && chmod 600 '/opt/my-app/.env'
```

- **`.env`**: `chmod 600` (`root:root`) — read by the Docker daemon and injected into container environments.
- **`secrets/` directory**: `chmod 700` (`root:root`) — non-root host users cannot list or enter it.
- **`secrets/<name>` files**: `chmod 444` — bind-mounted read-only (`:ro`) to `/run/secrets/<name>` so **non-root containers** (e.g., `USER app`) can read them without `AccessDeniedException`.

---

## 3. Safe Registry Login

When pulling private images (`registry.password`), Konvey pipes the token directly into `docker login --password-stdin` via SSH `stdin`. The password never appears in CLI arguments, `ps aux`, or `--dry-run` output.

---

## 4. Automatic Profile Sanitization

When saving a profile from the TUI (`s` / `Ctrl+S`), Konvey automatically strips plaintext values from:
- `database.password`
- `registry.password`
- `secrets`
- Any `env` key containing `PASSWORD`, `SECRET`, `TOKEN`, `API_KEY`, `PRIVATE_KEY`, or `APP_KEY`

References (`env:` / `cmd:`) are preserved intact, and saved profile files in `~/.konvey/profiles/` are written with `chmod 600` inside a `chmod 700` directory.

---

## 5. Recommended Server Hardening

- Bind containers to your **VPC Private IP** (`container.bindIp: "10.110.0.17"`) rather than `0.0.0.0` when running behind an Nginx proxy on the same VPC.
- Restrict SSH (port 22) and app ports via Cloud Firewalls.
- Never commit production JSON files containing plaintext passwords to Git (add `*.prod.json` to `.gitignore`).
