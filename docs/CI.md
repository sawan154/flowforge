# FlowForge continuous integration

The workflow runs on pushes, pull requests and manual dispatch. It uses a GitHub-hosted Ubuntu runner, Temurin 25 and the Maven wrapper. The runner's Docker daemon supplies Testcontainers. No persistent development database, registry login, deployment keys or personal credentials are needed.

Maven runs clean verify. The summary includes suite counts and omits raw XML, application logs and exception text. Three integration suites must each execute at least one test. The total can grow beyond the current baseline of 828. If Maven fails, the report step still attempts to summarize available results. The image smoke test runs only after successful preceding steps. It builds an image on the runner and verifies authentication, execution and ownership against temporary PostgreSQL. It does not publish the image or deploy the service.

## Local checks

From the module root with Docker Desktop running, run these commands in PowerShell.

```powershell
python -B scripts/ci_report.py --check
.\mvnw.cmd -B -ntp clean verify
python -B scripts/ci_report.py
.\scripts\Verify-FlowForgeImage.ps1
```

Use the badge Markdown printed by the first command once origin points to your GitHub repository. The badge tracks main. The first remote run requires committing and pushing the workflow with Actions enabled. Check the Actions tab for the combined job status and download the summary artifact within seven days. A locally generated report only covers the test reports already on disk.
