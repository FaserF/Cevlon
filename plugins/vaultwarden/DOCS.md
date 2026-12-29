# Vaultwarden

Vaultwarden /alive health monitor and organization sync trigger (zero vault secret access).

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Vaultwarden**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
base_url: ""
allow_private_network: false
```

## Actions & Workflow Usage

- `vaultwarden.alive`: Check Vaultwarden /alive endpoint

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/vaultwarden/actions/<action>`.
