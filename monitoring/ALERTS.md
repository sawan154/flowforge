# FlowForge alert drill

Start the Phase 9.4 monitoring stack first. From the project root run
`./scripts/Test-FlowForgeAlerts.ps1`. Leave other demo clients idle. This script
runs promtool against synthetic samples before recreating only the demo
Prometheus service. The existing samples volume stays attached. The in-memory
demo receives eight asynchronous executions and twelve pairs of sequential
and parallel executions. Use the last five minutes in Grafana.

| Rule | Demo condition |
| --- | --- |
| FlowForgeDown | Every scrape target is down or missing |
| FlowForgeFailureRate | Failed share above 20% with an estimated five or more executions in one minute |
| FlowForgeQueueHigh | At least 80% of queue capacity occupied |
| FlowForgeSlow | Estimated one-minute P95 above one second |

Each condition must hold for ten seconds. Tests check healthy, pending (no firing)
and firing expectations. Only the latency rule is deliberately triggered live.
The other scenarios use synthetic samples. These thresholds suit this local
demo and should be tuned for real service objectives. Rules appear in
[Prometheus](http://localhost:9090/alerts). No external notifications are sent.
After installation, repeat the live drill with `python -B scripts/verify_alerts.py`.
