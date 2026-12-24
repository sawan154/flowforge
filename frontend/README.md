# FlowForge console

React and Vite frontend. Use Node 22.12+ or Node 24 with npm. From this folder run `npm ci`, `npm test`, then `npm run dev`. Open the local URL printed by Vite. For a production build run `npm run build` and `npm run preview`.

## Demo

No environment variables are necessary. The default build uses browser memory and generated sample runs. Create a workflow, add tasks, select earlier dependencies to create branches, then start a run and inspect its graph. Click a failed execution and a failed task to see example retry history. Simulated tasks take 1.2 seconds per level. Retry and timeout settings are metadata in demo mode. Reloading resets the session. Statistics come from the displayed period of sample runs and are not performance measurements.

## Deploy only the frontend

From this folder run `npx vercel login` and `npx vercel deploy --prod`. Choose your account, create a new project, use the current directory and accept Vite defaults. Alternatively, import the GitHub repository on Vercel with Root Directory set to frontend. Leave VITE_LIVE unset for the demo. Check that the site displays Demo mode, create a workflow and start a run. No backend or database credentials belong in the frontend.

## Later integration

For local integration start the secured platform on port 18081. In PowerShell set `$env:VITE_LIVE="true"` before `npm run dev`. Vite proxies /api/v1 to that port. Register or sign in. The bearer token stays in memory. Refreshing signs you out. For production, provision a hosted HTTPS API and configure a same-origin reverse proxy for /api/v1/* before enabling VITE_LIVE=true and rebuilding. The development proxy does not run in production. Verify authentication, ownership, creation, execution, cancellation and history against the deployed backend before enabling public access.
