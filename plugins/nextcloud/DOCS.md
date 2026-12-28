# Nextcloud

Nextcloud OCS server health, recent activity card, and share-link helper (sandboxed JS).

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Nextcloud**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
base_url: ""
allow_private_network: false
```

## Actions & Workflow Usage

- `nextcloud.status`: Check Nextcloud OCS server status

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/nextcloud/actions/<action>`.
