import { test } from "node:test";
import assert from "node:assert/strict";
import { examples, levels, sample, history, live, api } from "../src/data.js";
const order = examples[0];
const run = (ms, mode = "AUTO", fail = false) =>
  sample(order, "one", ms, mode, new Date().toISOString(), fail);
test("demo is the default and sample executions have unique IDs", () => {
  assert.equal(live, false);
  const data = history();
  assert.equal(new Set(data.map((r) => r.executionId)).size, data.length);
});
test("fork and join respect dependencies", () => {
  assert.deepEqual(
    levels(order.tasks).map((l) => l.map((t) => t.id)),
    [["A"], ["B", "C"], ["D"], ["E"]],
  );
  assert.deepEqual(
    run(1500).tasks.map((t) => t.status),
    ["COMPLETED", "RUNNING", "RUNNING", "PENDING", "PENDING"],
  );
});
test("sequential processing waits for each task", () => {
  assert.equal(run(4800, "PARALLEL").status, "COMPLETED");
  assert.equal(run(4800, "SEQUENTIAL").status, "RUNNING");
  assert.equal(run(6000, "SEQUENTIAL").status, "COMPLETED");
});
test("terminal failure records retries and blocks downstream tasks", () => {
  const r = run(6000, "PARALLEL", true);
  assert.equal(r.status, "FAILED");
  assert.equal(r.tasks[1].attempts[1].failureType, "TIMEOUT");
  assert.equal(r.tasks.at(-1).status, "SKIPPED");
});
test("reject cycles and dangling dependencies", () => {
  for (const dependency of ["A", "missing"])
    assert.throws(() => levels([{ id: "A", dependencies: [dependency] }]));
});
test("API uses the same origin and sends bearer credentials", async (t) => {
  t.mock.method(globalThis, "fetch", async (path, opts) => {
    assert.equal(path, "/api/v1/workflows");
    assert.equal(opts.headers.Authorization, "Bearer fixture");
    assert.equal(opts.method, "GET");
    return Response.json([]);
  });
  assert.deepEqual(await api("/workflows", "fixture"), []);
});
test("expired session returns a typed 401", async (t) => {
  t.mock.method(globalThis, "fetch", async () =>
    Response.json({ message: "expired" }, { status: 401 }),
  );
  await assert.rejects(api("/executions", "expired"), { status: 401 });
});
