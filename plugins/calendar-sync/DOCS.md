# Calendar Sync

CalDAV/ICS upcoming events connector card and manual sync trigger (sandboxed JS).

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Calendar Sync**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
ics_url: ""
lookahead_days: 7
```

## Actions & Workflow Usage

- `calendar_sync.refresh`: Refresh upcoming calendar events

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/calendar-sync/actions/<action>`.
