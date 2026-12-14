# CI/CD & GitHub Actions

Run Konvey headlessly (`--ci` / `-y`) in GitHub Actions or any CI pipeline without launching the TUI.

---

## Example: Build Image → Push to GHCR → Deploy with Konvey

```yaml title=".github/workflows/deploy.yml"
name: Deploy

on:
  push:
    branches: [main]

jobs:
  deploy:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v6

      - name: Set up SSH key
        run: |
          mkdir -p ~/.ssh
          printf '%s\n' "${{ secrets.DEPLOY_SSH_KEY }}" > ~/.ssh/id_ed25519
          chmod 600 ~/.ssh/id_ed25519

      - name: Install Konvey
        run: |
          git clone --depth 1 https://github.com/k-wrk/konvey.git /tmp/konvey
          cd /tmp/konvey && ./gradlew installDist -q

      - name: Deploy with Konvey
        env:
          DB_PASSWORD: ${{ secrets.DB_PASSWORD }}
          GHCR_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        run: |
          /tmp/konvey/konvey -c ./deploy/prod.json --ci
```

---

## Exit Codes & Behavior in `--ci` Mode

- Validates the JSON config first (fails fast on missing fields).
- Runs all Preflight checks; aborts with exit code `1` if any check fails.
- Streams deployment progress and logs to `stdout` / `stderr`.
- Automatically rolls back to `<app>:previous` if `postDeployCmd` or healthcheck polling fails.
