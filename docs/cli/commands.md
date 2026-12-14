# Commands Reference

```text
konvey [subcommand] [options]
```

---

## Subcommands

| Command | Description |
| :--- | :--- |
| `konvey -c <file>` | Launch the interactive 5-step deployment TUI. |
| `konvey -c <file> --ci` | Run preflight + deploy headlessly (non-interactive, CI/CD friendly). |
| `konvey status -c <file> [--host H]` | Show remote container status, CPU/RAM usage, and local/public healthcheck. |
| `konvey logs -c <file> [--tail N] [-f]` | Stream remote container logs over SSH (`--tail 100` by default). |
| `konvey releases -c <file> [--host H]` | List tagged Docker release images available on the server(s). |
| `konvey rollback -c <file> [--to <tag>]` | Restore `<app>:previous` (or a specific `<tag>` via `--to`), restart Compose without rebuilding, and verify healthcheck. |
| `konvey prune -c <file> [--all]` | Remove dangling Docker images (`--all` also runs `docker builder prune -f`). |
| `konvey lock [status\|release] -c <file>` | Inspect or manually release the remote deploy lock (`.konvey.lock`). |
| `konvey audit -c <file> [--tail N]` | Show remote deploy/rollback audit history (`.konvey-audit.log`). |
| `konvey exec -c <file> -- <cmd>` | Execute a one-off command inside the running app container via `docker compose exec`. |
| `konvey shell -c <file>` | Open an interactive shell inside the running app container (`ssh -t`). |
| `konvey sync-nginx -c <file>` | Upload Nginx config to proxy, validate with `nginx -t`, and reload (auto-restores on error). |
| `konvey do-sync -c <file>` | Verify VPC Private IP, create VPC Peering if needed, and add Droplet to Managed DB Trusted Sources. |
| `konvey completion [zsh\|bash]` | Print shell completion script (`source <(konvey completion zsh)`). |
| `konvey upgrade [--check] [--version vX.Y.Z]` | Self-upgrade `konvey` from GitHub Releases with SHA-256 verification. |
| `konvey <alias> [args...]` | Execute a custom alias defined in `"aliases"` in your JSON config (e.g., `konvey artisan migrate:status`). |

---

## Flags & Options

| Flag | Alias | Description |
| :--- | :--- | :--- |
| `--init [name]` | — | Launch the interactive TUI wizard to generate a config JSON. |
| `--stack <name>` | — | Stack preset for `--init -y`: `spring`, `laravel`, `django`, `node`, `generic`. |
| `--config <file>` | `-c` | Path to a JSON config file (auto-discovers `./konvey.json` or `./.konvey.json` when omitted). |
| `--profile <name>` | `-p` | Load/save profile at `~/.konvey/profiles/<name>.json`. |
| `--ci` | `--yes`, `-y` | Non-interactive mode (runs deploy headlessly, or generates template without TUI when used with `--init`). |
| `--dry-run` | — | Simulate SSH commands without modifying the remote server. |
| `--tail <N>` | — | Number of log lines for `konvey logs` (default: `100`). |
| `--follow` | `-f` | Follow live log output in `konvey logs`. |
| `--all` | `-a` | Also clear Docker build cache in `konvey prune`. |
| `--to <tag>` | — | Target release tag for `konvey rollback` (defaults to `previous`). |
| `--skip-pre-deploy` | — | Skip `deploy.preDeployCmd` during deploy. |
| `--pull` | — | Pass `--pull` to `docker compose build` to refresh base images. |
| `--lock-wait` | — | Wait for an active remote deploy lock instead of failing immediately. |
| `--trace` | — | Print a Docker container lifecycle event timeline (`stop`/`start`/`healthy`) after deploy. |
| `--host <host>` | — | Filter a specific host in multi-server (`servers`) configurations. |
| `--do-token <token>` | — | DigitalOcean API token (defaults to `DIGITALOCEAN_TOKEN` env var). |
| `--no-banner` | — | Skip the startup splash screen when launching the TUI. |
| `--list-profiles` | — | List saved profiles in `~/.konvey/profiles/`. |
| `--version` | `-v` | Print the installed Konvey version. |
| `--help` | `-h` | Display CLI help. |
