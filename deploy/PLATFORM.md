# Local four-service deployment

From the module root in Windows PowerShell run `./scripts/FlowForgePlatform.ps1`. Docker Desktop must be in Linux container mode. The launcher reuses the Phase 11.1 Dockerfile, Phase 9 dashboard and alert rules, and the Phase 9.4 and 10.7 Python helpers. Python 3.9+ is required. On Linux use `python3 -B scripts/flowforge_platform.py start`.

The flowforge-platform project has its own PostgreSQL data, Grafana and Prometheus volumes. It never connects to the development database. Start rebuilds the app and runs a check. Each check adds one workflow and two execution records to the dedicated database. It reuses one local test user. The checks do not restart a running database.

| PowerShell command | Purpose |
| --- | --- |
| `./scripts/FlowForgePlatform.ps1 status` | List service health |
| `./scripts/FlowForgePlatform.ps1 verify` | Repeat API and metrics checks |
| `./scripts/FlowForgePlatform.ps1 stop` | Remove services and network while retaining volumes |
| `./scripts/FlowForgePlatform.ps1 start` | Start again with existing credentials and volumes |

Use http://127.0.0.1:18081/actuator/health, http://127.0.0.1:19090/alerts and http://127.0.0.1:13000/d/flowforge-overview. PostgreSQL has no host port. Grafana allows anonymous local viewers. Prometheus and Grafana use plain HTTP on loopback. Keep this deployment local.

The launcher creates ~/.flowforge/platform/settings.json with random credentials in your user profile. Keep it private and retain it alongside database backups. Deleting it can prevent reconnection to the existing volume. Docker administrators can inspect environment values. Do not share this file, full Compose configuration or Docker inspect output. This local setup uses one database role. External hosting still requires hardened credential storage, network controls, TLS and a backup policy.

Troubleshooting: run `./scripts/FlowForgePlatform.ps1 status` then `docker logs --tail 40 flowforge-platform-app-1` if supported, or use Docker Desktop's container logs. Redact secrets before sharing.
