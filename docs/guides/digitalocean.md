# DigitalOcean VPC & DB Sync (`do-sync`)

When deploying on DigitalOcean Droplets + Managed Databases, `konvey do-sync` uses the DigitalOcean v2 API to automatically:

1. Verify your app Droplet's VPC Private IP matches `container.bindIp`.
2. Create a **VPC Peering** connection between your App Droplet and Nginx Proxy Droplet if they live in different VPCs.
3. Add your App Droplet to the **Trusted Sources** firewall of your Managed Database cluster.

---

## 1. Configure `digitalOcean` in Your JSON

```json
"digitalOcean": {
  "databaseClusterId": "a1b2c3d4-e5f6-7890-abcd-ef1234567890"
}
```

---

## 2. Run `do-sync`

```bash
DIGITALOCEAN_TOKEN=dop_v1_... konvey do-sync -c ./my-app.json
```

Or pass the token explicitly:

```bash
konvey do-sync -c ./my-app.json --do-token dop_v1_...
```

!!! tip "Run `do-sync` before your first deploy"
    Without adding the Droplet to Managed Database Trusted Sources, the Preflight TCP check will fail before the build starts.
