# FlowForge monitoring demo

Run `./scripts/Start-FlowForgeMonitoring.ps1` from the module root in Windows PowerShell with Docker Desktop running, Java 25 and Python 3 available. The wrapper packages the application with tests skipped, builds a separate in-memory demo container and starts Prometheus and Grafana. Leave the local ports 18080, 9090 and 3000 free. The first image downloads may take several minutes.

Open [Workflow operations](http://127.0.0.1:3000/d/flowforge-overview) or [Prometheus targets](http://127.0.0.1:9090/targets). Grafana allows anonymous viewing on localhost. This stack is for local demos only. The management port stays on the Compose network. The demo ignores your PostgreSQL workflows.

Run `python scripts/verify_monitoring.py` again for another pair of executions. Each check creates a unique two-task DELAY workflow. One-minute rates and latency estimates need recent activity. Idle latency gaps are expected. A successful run checks series availability and both counter changes. It does not exercise failures, timeouts or queue saturation.

Stop only the demo with `docker compose -p flowforge-monitoring -f monitoring/compose.yaml down`. The in-memory workflows disappear. Prometheus samples remain in the project volume for up to two days subject to the size limit. Add -v only to intentionally discard demo volumes.
