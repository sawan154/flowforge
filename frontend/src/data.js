export const live = import.meta.env?.VITE_LIVE === "true";
export const active = (r) =>
  ["PENDING", "RUNNING", "QUEUED", "ACCEPTED", "CANCELLING"].includes(
    r?.status,
  );
export const id = () => crypto.randomUUID();
export async function api(path, token, body) {
  const res = await fetch("/api/v1" + path, {
    method: body ? "POST" : "GET",
    headers: {
      ...(token ? { Authorization: "Bearer " + token } : {}),
      ...(body ? { "Content-Type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    cache: "no-store",
  });
  const data = await res.text();
  let json;
  try {
    json = data ? JSON.parse(data) : null;
  } catch {
    throw Error("API unavailable. Check the backend connection.");
  }
  if (!res.ok)
    throw Object.assign(
      Error(
        Object.values(json?.details || {}).join(" · ") ||
          json?.message ||
          "Request failed (" + res.status + ")",
      ),
      { status: res.status },
    );
  return json;
}
function flow(name, items) {
  return {
    id: name.toLowerCase().replaceAll(" ", "-"),
    name,
    tasks: items.map(([name, ...dependencies], i) => ({
      id: String.fromCharCode(65 + i),
      name,
      type: i ? "DELAY" : "LOG",
      dependencies,
    })),
  };
}
export const examples = [
  flow("Order processing", [
    ["Receive order"],
    ["Verify payment", "A"],
    ["Check inventory", "A"],
    ["Confirm order", "B", "C"],
    ["Notify customer", "D"],
  ]),
  flow("Document indexing", [
    ["Upload file"],
    ["Extract text", "A"],
    ["Get metadata", "A"],
    ["Build index", "B", "C"],
  ]),
  flow("Daily data sync", [
    ["Fetch records"],
    ["Validate rows", "A"],
    ["Sync records", "B"],
  ]),
  flow("Report generation", [
    ["Load sales"],
    ["Load costs"],
    ["Aggregate", "A", "B"],
    ["Send report", "C"],
  ]),
  flow("User onboarding", [
    ["Create profile"],
    ["Set defaults", "A"],
    ["Send welcome", "A"],
  ]),
];
export function levels(tasks) {
  let done = new Set(),
    list = [];
  while (done.size < tasks.length) {
    const next = tasks.filter(
      (t) => !done.has(t.id) && t.dependencies.every((x) => done.has(x)),
    );
    if (!next.length)
      throw Error("Check dependencies for cycles or missing tasks.");
    list.push(next);
    next.forEach((t) => done.add(t.id));
  }
  return list;
}
export function sample(w, i, elapsed, mode, createdAt, failed = false) {
  const layers =
    mode === "SEQUENTIAL"
      ? levels(w.tasks)
          .flat()
          .map((t) => [t])
      : levels(w.tasks);
  const step = 1200,
    limit = failed ? 2 : layers.length;
  const finished = elapsed >= step * limit;
  const tasks = layers.flatMap((l, j) =>
    l.map((t) => {
      const status =
        j >= limit
          ? "SKIPPED"
          : elapsed < j * step
            ? "PENDING"
            : elapsed < (j + 1) * step
              ? "RUNNING"
              : failed && j === 1
                ? "FAILED"
                : "COMPLETED";
      const attempts =
        status === "FAILED"
          ? [
              {
                attemptNumber: 1,
                successful: false,
                failureType: "TIMEOUT",
                retryDelayMs: 100,
              },
              {
                attemptNumber: 2,
                successful: false,
                failureType: "TIMEOUT",
                retryDelayMs: 0,
              },
            ]
          : status === "COMPLETED"
            ? [{ attemptNumber: 1, successful: true, retryDelayMs: 0 }]
            : [];
      return {
        taskName: t.name,
        taskId: t.id,
        taskType: t.type,
        dependencies: t.dependencies,
        status,
        attempts,
        durationMs:
          j >= limit ? 0 : Math.max(0, Math.min(step, elapsed - step * j)),
        retryCount: Math.max(0, attempts.length - 1),
        totalRetryDelayMs: attempts.length === 2 ? 100 : 0,
      };
    }),
  );
  return {
    executionId: i,
    mode,
    workflowId: w.id,
    workflowName: w.name,
    createdAt,
    status: finished ? (failed ? "FAILED" : "COMPLETED") : "RUNNING",
    durationMs: Math.min(limit * step, elapsed),
    tasks,
  };
}
export function history() {
  let age = 0;
  return Array.from({ length: 148 }, (_, i) => {
    age +=
      i < 5
        ? [2, 6, 7, 12, 16][i]
        : 13 + Math.floor(105 * Math.pow(Math.sin(i * 0.23), 2));
    return sample(
      examples[i % 5],
      id(),
      50000,
      i % 7 === 3 ? "SEQUENTIAL" : i % 3 ? "PARALLEL" : "AUTO",
      new Date(Date.now() - age * 60000).toISOString(),
      [2, 13, 32, 37, 69, 85, 97, 120].includes(i),
    );
  });
}
