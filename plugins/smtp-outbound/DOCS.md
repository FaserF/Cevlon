# SMTP Outbound

Outbound SMTP email connector (STARTTLS/SSL) for workflow alerts and digests.

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **SMTP Outbound**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
host: ""
port: 587
from_addr: ""
use_ssl: false
starttls: true
```

## Actions & Workflow Usage

- `smtp_outbound.send`: Send an email message via configured SMTP relay
- `smtp_outbound.test`: Send a connectivity test email

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/smtp-outbound/actions/<action>`.
