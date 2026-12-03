# Nginx + Cloudflare SSL (`sync-nginx`)

Konvey generates a production-ready Nginx reverse proxy config and can automatically upload, validate (`nginx -t`), and reload it on your Nginx proxy server with automatic backup/restore on failure.

---

## 1. Configure the `proxy` Block

Add a `proxy` section to your JSON config:

```json
"proxy": {
  "host": "146.190.1.5",
  "user": "root",
  "port": 22,
  "sshKey": "~/.ssh/id_ed25519",
  "sitesAvailableDir": "/etc/nginx/sites-available",
  "sitesEnabledDir": "/etc/nginx/sites-enabled",
  "sslCert": "/etc/nginx/certs/cloudflare.pem",
  "sslKey": "/etc/nginx/certs/cloudflare.key"
}
```

---

## 2. Sync Nginx Automatically

```bash
konvey sync-nginx -c ./my-app.json
```

What `sync-nginx` does:
1. Backs up any existing `/etc/nginx/sites-available/<app>.conf` to `.ktdeploy.bak`.
2. Uploads the generated Nginx upstream + HTTPS server block (`X-Forwarded-Proto https`, HTTP/1.1 keepalive).
3. Creates the symlink in `sites-enabled/`.
4. Runs `nginx -t`. If validation fails, automatically restores the previous config.
5. Reloads Nginx (`systemctl reload nginx`) and cleans up the backup.

---

## 3. Cloudflare Setup

1. Create a proxied `A` record (e.g., `app.example.com`) pointing to your Nginx proxy's public IP.
2. Set Cloudflare SSL/TLS mode to **Full (strict)** with a Cloudflare Origin Certificate installed at `proxy.sslCert` / `proxy.sslKey`.
3. Set `container.bindIp` to your app Droplet's **VPC Private IP** (`10.110.x.x`) so traffic from Nginx to your app never crosses the public internet.
