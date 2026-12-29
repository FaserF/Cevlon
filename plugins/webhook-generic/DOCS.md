# Generic Webhook

Outbound HTTP(S) webhook dispatcher with HMAC-SHA256 signing, retries, and SSRF protection.

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Generic Webhook**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
default_url: ""
allow_private_network: false
```

## Actions & Workflow Usage

- `webhook_generic.send`: Send an outbound signed HTTP(S) webhook request

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/webhook-generic/actions/<action>`.
