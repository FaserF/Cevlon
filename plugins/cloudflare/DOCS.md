# Cloudflare

Manage Cloudflare zones, DNS records, cache purges, and tunnel health via v4 REST API.

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Cloudflare**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
account_id: ""
```

## Actions & Workflow Usage

- `cloudflare.list_zones`: List Cloudflare zones
- `cloudflare.upsert_dns`: Create or update a DNS record
- `cloudflare.purge_cache`: Purge zone cache
- `cloudflare.list_tunnels`: List Cloudflare Tunnel health

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/cloudflare/actions/<action>`.
