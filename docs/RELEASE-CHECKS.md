# FlowForge release checks

Use this checklist before sharing the repository or promoting a deployment. The automated checks cover the staged Git snapshot, local history and disposable test environments. Provider settings and credentials require a separate review.

## Run the local checks

Use a complete local clone with Git, Python 3.9+, Docker Desktop in Linux container mode, JDK 25 and Node.js 22.12+ or 24. Start Docker. From the repository root, review the staged changes, then run the checks.

```powershell
git status --short
git diff --cached --stat
python -B scripts/review_release.py --verify
```

The [review script](../scripts/review_release.py) stops on unexpected untracked or unstaged files. Inspect them locally and stage only files intended for the release. Keep credentials out of the index. The script never commits, pushes, changes repository visibility or submits workflows to the hosted API.

| Check | What a pass means |
| --- | --- |
| Repository | Git ignores common local environment and build paths. The index has no flagged credential filenames, generated directories, symlinks or unresolved entries. |
| Deployment source | The Vercel configuration contains the expected Render destination, cache policy and selected browser headers. The runtime image declares the expected user and profiles. |
| Local history | Gitleaks scanned a temporary copy of commits reachable through local refs and HEAD. This excludes unfetched refs, reflogs and unreachable objects. |
| Staged files | Gitleaks scanned a temporary export of the index, including newly staged files. Ignored working files such as a private local environment file are outside this scan. |
| Frontend | npm installed the locked dependencies in a temporary copy, ran the console tests and built with `VITE_LIVE=true`. Gitleaks scanned the fresh output. |
| Backend | Maven completed `clean verify` and the [CI report](CI.md) checked the test summaries. This regenerates the local `target/` directory. |
| Authorization | The [security drill](../scripts/verify_flowforge_security.py) used temporary PostgreSQL and two JVM boots to check ownership, cross-account isolation, retained history, account deactivation and role changes. |

For the repository checks alone, omit `--verify`. By default, the script runs a pinned Gitleaks image with network access disabled and temporary folders mounted read-only. Docker may download the image first. To use an installed Gitleaks v8 binary, add `--native`. Full verification still needs Docker for integration tests.

A failed check returns a nonzero exit code. Inspect the named step locally. Keep raw logs private. If the scan identifies a real credential, revoke or rotate it with the provider, replace all dependent configurations and review access logs. Removing the string from the current file leaves prior commits unchanged.

## Check hosted settings separately

- **Neon.** Confirm that any previously disclosed credential has been replaced. Check the login role and the privileges needed by the application and Flyway. Restart the compute if existing sessions must be disconnected immediately. This briefly interrupts connections.
- **Render.** Update every affected database secret, including a separate Flyway password if configured. Confirm `postgres,jwt` are active. Keep the signing key and database credentials on the server. Check startup and migrations after redeploying.
- **Vercel.** The production console uses the public build flag `VITE_LIVE=true`. Keep credentials out of all `VITE_` variables. Check the deployed [API rewrite](../frontend/vercel.json) and the Production environment separately from Preview.
- **Access.** In a signed-out browser, check that the [console](https://flowforge-console.vercel.app/) shows the login screen. The [identity endpoint](https://flowforge-console.vercel.app/api/v1/auth/me) should return HTTP 401 without a token. Sign in with a test account and confirm that its saved workflow history remains available.
- **Monitoring.** The [local platform](../deploy/PLATFORM.md) binds monitoring services to loopback. Keep the anonymous Grafana viewer local. Review sign-in and registration rate limits on the public API host as well as the frontend proxy.
- **GitHub.** Check repository visibility, collaborators, Actions permissions, workflow dependency references, branch rules and the latest CI result. Inspect screenshots, logs and examples for personal data before sharing them.

## What remains outside the automated checks

A passing scan means the configured rules found no matches in the scanned content. It cannot establish that all credentials are safe. The script does not inspect provider dashboards, perform dependency vulnerability analysis, validate backups or audit third-party access. Review package advisories and test recovery from a backup separately before relying on the service for sensitive workloads.

[Neon role management](https://neon.com/docs/manage/roles) · [Gitleaks](https://github.com/gitleaks/gitleaks) · [GitHub Actions security](https://docs.github.com/en/actions/reference/security/secure-use) · [Vite environment variables](https://vite.dev/guide/env-and-mode)
