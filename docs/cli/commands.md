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
| `konvey status -c <file>` | Show remote container status, CPU/RAM usage, and local/public healthcheck. |
| `konvey logs -c <file> [--tail N] [-f]` | Stream remote container logs over SSH (`--tail 100` by default). |
| `konvey rollback -c <file>` | Restore `<app>:previous`, restart Compose without rebuilding, and verify healthcheck. |
| `konvey prune -c <file> [--all]` | Remove dangling Docker images (`--all` also runs `docker builder prune -f`). |
| `konvey sync-nginx -c <file>` | Upload Nginx config to proxy, validate with `nginx -t`, and reload (auto-restores on error). |
| `konvey do-sync -c <file>` | Verify VPC Private IP, create VPC Peering if needed, and add Droplet to Managed DB Trusted Sources. |

---

## Flags & Options

| Flag | Alias | Description |
| :--- | :--- | :--- |
| `--init [name]` | — | Launch the interactive TUI wizard to generate a config JSON. |
| `--stack <name>` | — | Stack preset for `--init -y`: `spring`, `laravel`, `django`, `node`, `generic`. |
| `--config <file>` | `-c` | Path to a JSON config file. |
| `--profile <name>` | `-p` | Load/save profile at `~/.konvey/profiles/<name>.json`. |
| `--ci` | `--yes`, `-y` | Non-interactive mode (runs deploy headlessly, or generates template without TUI when used with `--init`). |
| `--dry-run` | — | Simulate SSH commands without modifying the remote server. |
| `--tail <N>` | — | Number of log lines for `konvey logs` (default: `100`). |
| `--follow` | `-f` | Follow live log output in `konvey logs`. |
| `--all` | `-a` | Also clear Docker build cache in `konvey prune`. |
| `--do-token <token>` | — | DigitalOcean API token (defaults to `DIGITALOCEAN_TOKEN` env var). |
| `--list-profiles` | — | List saved profiles in `~/.konvey/profiles/`. |
| `--help` | `-h` | Display CLI help. |
