# Wiki.js

Wiki.js GraphQL page search provider and recent-pages connector card (sandboxed JS).

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Wiki.js**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
base_url: ""
allow_private_network: false
```

## Actions & Workflow Usage

- `wiki_js.search`: Search Wiki.js pages via GraphQL

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/wiki-js/actions/<action>`.
