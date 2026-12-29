# Docker Host

Monitor container health and trigger allowlisted restarts via local Docker socket or HTTPS API.

## Setup

1. Open **Plugins & Sync** in Cevlon and enable **Docker Host**.
2. Configure required options and encrypted secrets.
3. Save to synchronize across connected devices via Fleet Sync.

## Configuration

```yaml
enabled: false
socket_path: "/var/run/docker.sock"
docker_url: ""
allow_private_network: true
```

## Actions & Workflow Usage

- `docker_host.list_containers`: List Docker containers and health status
- `docker_host.restart_container`: Restart a container by ID or name

Use this plugin inside **Routine Studio** (`kind: connector`) or call `POST /api/v1/connectors/docker-host/actions/<action>`.
