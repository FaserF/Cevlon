# Chat Webhooks

Unified alert webhook connector for Discord, Slack, Microsoft Teams, and Mattermost.

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Chat Webhooks**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
default_provider: "slack"
allow_private_network: false
```

## Actions & Workflow Usage

- `chat_webhooks.send`: Dispatch a formatted alert to Discord, Slack, Teams, or Mattermost

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/chat-webhooks/actions/<action>`.
