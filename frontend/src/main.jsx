import React, { useState as state, useEffect as effect, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  LayoutDashboard,
  Workflow,
  History,
  Plus,
  Play,
  ChevronDown,
  ArrowRight,
  CalendarDays,
  CheckCircle2,
  Timer,
  Activity,
  Box,
  Mail,
  ReceiptText,
  CreditCard,
  PackageCheck,
  GitBranch,
  Minus,
  Maximize,
  Search,
  X,
  ArrowLeft,
  LogOut,
  Eye,
  EyeOff,
  RefreshCw,
  ChevronRight,
  CircleStop,
  Trash2,
  TriangleAlert,
  Layers,
  Radio,
  MousePointer2,
} from "lucide-react";
import "@fontsource-variable/inter/index.css";
import "@fontsource/ibm-plex-mono/latin-400.css";
import "./style.css";
import {
  api,
  examples,
  levels,
  sample,
  id,
  history,
  active,
  live,
} from "./data";
const dur = (n) =>
  n == null ? "—" : n < 1000 ? n + " ms" : (n / 1000).toFixed(2) + " s";
const age = (d) => {
  const m = Math.max(0, Math.floor((Date.now() - Date.parse(d)) / 60000));
  return m < 1
    ? "Just now"
    : m < 60
      ? m + " min ago"
      : m < 1440
        ? Math.floor(m / 60) + " hr ago"
        : new Date(d).toLocaleDateString();
};
const icons = [ReceiptText, CreditCard, Box, PackageCheck, Mail];
const palette = ["#7045ed", "#2877e8", "#dc8422", "#0b9e80", "#d74d94"];
const label = (s) => s[0] + s.slice(1).toLowerCase();
function Status({ s }) {
  return (
    <span className={"status " + s}>
      <i />
      {label(s)}
    </span>
  );
}
function Select({ value, set, items, icon: Icon, title }) {
  return (
    <label className="select">
      {Icon && <Icon />}
      <select
        aria-label={title}
        value={value}
        onChange={(e) => set(e.target.value)}
      >
        {items.map(([v, t]) => (
          <option key={v} value={v}>
            {t}
          </option>
        ))}
      </select>
      <ChevronDown />
    </label>
  );
}
function Metric({ title, value, values, color, icon: Icon }) {
  const max = Math.max(...values),
    min = Math.min(...values);
  const points = values.map((v, i) => [
    (i * 110) / (values.length - 1),
    33 - (28 * (v - min)) / (max - min || 1),
  ]);
  const line = points
    .map(([x, y], i) =>
      i
        ? "C" +
          (x - 4) +
          " " +
          points[i - 1][1] +
          " " +
          (x - 4) +
          " " +
          y +
          " " +
          x +
          " " +
          y
        : "M0 " + y,
    )
    .join(" ");
  return (
    <article className="card metric" style={{ "--accent": color }}>
      <div className="row">
        <span className="tile">
          <Icon />
        </span>
        {title}
      </div>
      <strong>{value}</strong>
      <svg className="spark" viewBox="0 0 110 42" aria-hidden="true">
        <defs>
          <linearGradient id={"g" + color.slice(1)} x2="0" y2="1">
            <stop stopColor={color} stopOpacity=".23" />
            <stop offset="1" stopColor={color} stopOpacity="0" />
          </linearGradient>
        </defs>
        <path d={line + " L110 42H0Z"} fill={"url(#g" + color.slice(1) + ")"} />
        <path
          d={line}
          fill="none"
          stroke={color}
          strokeWidth="2"
          strokeLinejoin="round"
        />
      </svg>
    </article>
  );
}
function Metrics({ runs, days }) {
  const windowMs = days * 86400000,
    now = Date.now(),
    bins = Array.from({ length: 16 }, () => []);
  runs.forEach((r) => {
    const i =
      15 - Math.floor(((now - Date.parse(r.createdAt)) / windowMs) * 16);
    bins[Math.min(15, i)]?.push(r);
  });
  const ended = (a) => a.filter((r) => !active(r));
  const rate = (a) =>
    (ended(a).filter((r) => r.status === "COMPLETED").length * 100) /
    (ended(a).length || 1);
  const avg = (a) =>
    ended(a).reduce((n, r) => n + (r.durationMs || 0), 0) /
    (ended(a).length || 1);
  const retries = (a) =>
    a.reduce(
      (n, r) =>
        n + (r.tasks || []).reduce((m, t) => m + (t.retryCount || 0), 0),
      0,
    );
  return (
    <div className="metrics">
      <Metric
        title="Total executions"
        value={runs.length}
        icon={Activity}
        values={bins.map((a) => a.length)}
        color="#7249ef"
      />
      <Metric
        title="Success rate"
        value={ended(runs).length ? rate(runs).toFixed(1) + "%" : "—"}
        icon={CheckCircle2}
        color="#0aa67b"
        values={bins.map(rate)}
      />
      <Metric
        title="Avg. duration"
        value={ended(runs).length ? dur(Math.round(avg(runs))) : "—"}
        icon={Timer}
        color="#3380eb"
        values={bins.map(avg)}
      />
      <Metric
        title="Task retries"
        value={retries(runs)}
        icon={RefreshCw}
        color="#eb8b22"
        values={bins.map(retries)}
      />
    </div>
  );
}
function Graph({ flow, onPick, run }) {
  const [zoom, set] = state(1),
    ref = useRef(null),
    [size, resize] = state(950);
  effect(() => {
    const obs = new ResizeObserver(([e]) => resize(e.contentRect.width));
    obs.observe(ref.current);
    return () => obs.disconnect();
  }, []);
  const vertical = size < 750;
  const layers = levels(flow.tasks),
    width = vertical
      ? Math.max(size - 20, ...layers.map((l) => l.length * 162))
      : Math.max(215 * layers.length, size - 40),
    height = vertical
      ? layers.length * 91
      : Math.max(220, ...layers.map((l) => l.length * 100 + 28));
  const pts = new Map();
  layers.forEach((l, j) =>
    l.forEach((t, i) =>
      pts.set(
        t.id,
        vertical
          ? { x: width / 2 + (i - (l.length - 1) / 2) * 162, y: j * 91 + 46 }
          : {
              x:
                layers.length === 1
                  ? width / 2
                  : 96 + (j * (width - 192)) / (layers.length - 1),
              y: height / 2 + 100 * (i - (l.length - 1) / 2),
            },
      ),
    ),
  );
  return (
    <div className={vertical ? "canvas vertical" : "canvas"} ref={ref}>
      <div className="scroll">
        <div
          style={{ width: width * zoom, height: height * zoom, margin: "auto" }}
        >
          <div
            style={{
              width,
              height,
              position: "relative",
              transform: "scale(" + zoom + ")",
              transformOrigin: "0 0",
            }}
          >
            <svg width={width} height={height} className="edges">
              {flow.tasks.flatMap((t) =>
                t.dependencies.map((d) => {
                  const a = pts.get(d),
                    b = pts.get(t.id),
                    mid = (a.x + b.x) / 2;
                  return (
                    <path
                      key={JSON.stringify([d, t.id])}
                      d={
                        vertical
                          ? `M${a.x} ${a.y + 27} C${a.x} ${(a.y + b.y) / 2} ${b.x} ${(a.y + b.y) / 2} ${b.x} ${b.y - 27}`
                          : `M${a.x + 79} ${a.y} C${mid} ${a.y} ${mid} ${b.y} ${b.x - 79} ${b.y}`
                      }
                      fill="none"
                      stroke="#a48afa"
                      strokeWidth="2"
                    />
                  );
                }),
              )}
            </svg>
            {flow.tasks.map((t, i) => {
              const p = pts.get(t.id),
                Icon =
                  (flow.id === examples[0].id && icons[i]) ||
                  (t.type === "DELAY" ? Timer : Layers),
                r = run?.tasks?.find((x) => x.taskId === t.id);
              return (
                <button
                  key={t.id}
                  className={"node " + (r?.status || "")}
                  style={{ left: p.x, top: p.y, "--accent": palette[i % 5] }}
                  onClick={() => onPick(t, r)}
                  title={t.name}
                >
                  <span className="tile">
                    <Icon />
                  </span>
                  <span className="cut">
                    {t.name}
                    <small>{r?.status || t.type}</small>
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      </div>
      <div className="controls">
        <button
          aria-label="Zoom out"
          onClick={() => set(Math.max(0.45, zoom - 0.15))}
        >
          <Minus />
        </button>
        <button aria-label="Reset zoom" onClick={() => set(1)}>
          {Math.round(zoom * 100)}%
        </button>
        <button
          aria-label="Zoom in"
          onClick={() => set(Math.min(2, zoom + 0.15))}
        >
          <Plus />
        </button>
        <button
          aria-label="Fit graph"
          onClick={() => set(Math.min(1, (size - 12) / width, 300 / height))}
        >
          <Maximize />
        </button>
      </div>
    </div>
  );
}
function Runs({ runs, open, all }) {
  return (
    <section className="card">
      <div className="bar">
        <h2>{all ? "Recent executions" : "Execution history"}</h2>
        {all && (
          <button className="text" onClick={all}>
            View all <ArrowRight />
          </button>
        )}
      </div>
      <div className="table">
        {runs.length ? (
          <table>
            <thead>
              <tr>
                {[
                  "Workflow",
                  "Execution ID",
                  "Status",
                  "Duration",
                  "Started",
                  "",
                ].map((x) => (
                  <th key={x}>{x}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {runs.map((r, i) => (
                <tr key={r.executionId} onClick={() => open(r)}>
                  <td>
                    <button className="plain">
                      <span
                        className="tile"
                        style={{ "--accent": palette[i % 5] }}
                      >
                        <Workflow />
                      </span>
                      {r.workflowName || r.workflowId}
                    </button>
                  </td>
                  <td>
                    <code title={r.executionId}>
                      {r.executionId.slice(0, 8)}
                    </code>
                  </td>
                  <td>
                    <Status s={r.status} />
                  </td>
                  <td>{dur(r.durationMs)}</td>
                  <td title={r.startedAt || r.createdAt}>
                    {age(r.startedAt || r.createdAt)}
                  </td>
                  <td>
                    <ChevronRight />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p className="empty">No executions in this view.</p>
        )}
      </div>
    </section>
  );
}
function Modal({ title, close, children }) {
  const ref = useRef();
  effect(() => {
    ref.current.showModal();
    return () => ref.current?.close();
  }, []);
  return (
    <dialog ref={ref} onCancel={close}>
      <div className="bar">
        <h2>{title}</h2>
        <button aria-label="Close" onClick={close}>
          <X />
        </button>
      </div>
      {children}
    </dialog>
  );
}
function Editor({ save, busy }) {
  const [tasks, set] = state([
    { id: "A", name: "", type: "LOG", dependencies: [] },
  ]);
  const [name, rename] = state(""),
    [error, warn] = state("");
  function patch(i, props) {
    set(tasks.map((t, j) => (j === i ? { ...t, ...props } : t)));
  }
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        const title = name.trim();
        if (!title || tasks.some((t) => !t.name.trim()))
          return warn("Enter names for the workflow and each task.");
        save({
          name: title,
          id: "wf-" + id().slice(0, 12),
          tasks: tasks.map((t) => ({ ...t, name: t.name.trim() })),
        });
      }}
    >
      <label>
        Workflow name
        <input
          required
          maxLength={120}
          placeholder="e.g. Invoice processing"
          value={name}
          onChange={(e) => rename(e.target.value)}
        />
      </label>
      {tasks.map((t, i) => (
        <div className="task" key={t.id}>
          <div className="row">
            <b>{t.id}</b>
            <input
              aria-label={"Task " + t.id}
              required
              placeholder="Task name"
              maxLength={120}
              value={t.name}
              onChange={(e) => patch(i, { name: e.target.value })}
            />
            <Select
              title="Task type"
              value={t.type}
              set={(type) => patch(i, { type })}
              items={["LOG", "DELAY"].map((s) => [s, s])}
            />
            {i > 0 && (
              <button
                type="button"
                aria-label="Remove task"
                onClick={() =>
                  set(
                    tasks
                      .filter((x) => x !== t)
                      .map((x) => ({
                        ...x,
                        dependencies: x.dependencies.filter((d) => d !== t.id),
                      })),
                  )
                }
              >
                <Trash2 />
              </button>
            )}
          </div>
          {i > 0 && (
            <div className="deps">
              Depends on{" "}
              {tasks.slice(0, i).map((x) => (
                <label key={x.id}>
                  <input
                    type="checkbox"
                    checked={t.dependencies.includes(x.id)}
                    onChange={(e) =>
                      patch(i, {
                        dependencies: e.target.checked
                          ? [...t.dependencies, x.id]
                          : t.dependencies.filter((d) => d !== x.id),
                      })
                    }
                  />
                  {x.id}
                </label>
              ))}
            </div>
          )}
          <details>
            <summary>Retries & timeout</summary>
            <div className="row">
              {["maxAttempts", "timeoutMs"].map((k, j) => (
                <label key={k}>
                  {j ? "Timeout (ms, 0 disables)" : "Maximum attempts"}
                  <input
                    type="number"
                    required
                    min={j ? 0 : 1}
                    value={t.resilience?.[k] ?? (j ? 0 : 1)}
                    onChange={(e) =>
                      patch(i, {
                        resilience: {
                          ...t.resilience,
                          [k]:
                            e.target.value === "" ? "" : Number(e.target.value),
                        },
                      })
                    }
                  />
                </label>
              ))}
            </div>
          </details>
        </div>
      ))}
      <button
        type="button"
        onClick={() => {
          let n = tasks.length;
          const key = () => (n < 26 ? String.fromCharCode(65 + n) : "T" + n);
          while (tasks.some((t) => t.id === key())) n++;
          set([
            ...tasks,
            {
              id: key(),
              name: "",
              type: "DELAY",
              dependencies: [tasks.at(-1).id],
            },
          ]);
        }}
      >
        <Plus />
        Add task
      </button>
      {error && <p>{error}</p>}
      <button disabled={busy} className="primary">
        Create workflow
      </button>
    </form>
  );
}
function Login({ enter }) {
  const [signup, toggle] = state(false),
    [visible, setVisible] = state(false),
    [msg, say] = state(""),
    [busy, wait] = state(false);
  const visibilityLabel = visible ? "Hide password" : "Show password";
  async function submit(e) {
    e.preventDefault();
    setVisible(false);
    wait(true);
    say("");
    try {
      const body = Object.fromEntries(new FormData(e.target));
      const result = await api(
        signup ? "/auth/register" : "/auth/login",
        null,
        body,
      );
      if (signup) {
        toggle(false);
        say(result.message + " Sign in to continue.");
      } else if (result.accessToken) enter(result);
      else say("Login unavailable.");
    } catch (e) {
      say(e.message);
    } finally {
      wait(false);
    }
  }
  return (
    <div className="login card">
      <Logo />
      <form onSubmit={submit}>
        <h2>{signup ? "Create account" : "Sign in to FlowForge"}</h2>
        <label>
          Email
          <input name="email" type="email" autoComplete="email" required />
        </label>
        <div>
          <label htmlFor="account-password">Password</label>
          <div className="password-field">
            <input
              id="account-password"
              type={visible ? "text" : "password"}
              name="password"
              required
              autoComplete={signup ? "new-password" : "current-password"}
              autoCapitalize="none"
              autoCorrect="off"
              spellCheck={false}
            />
            <button
              type="button"
              aria-label={visibilityLabel}
              title={visibilityLabel}
              aria-controls="account-password"
              disabled={busy}
              onMouseDown={(event) => event.preventDefault()}
              onClick={() => setVisible((shown) => !shown)}
            >
              {visible ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
            </button>
          </div>
        </div>
        {msg && <span role="alert">{msg}</span>}
        <button className="primary" disabled={busy}>
          {signup ? "Register" : "Sign in"}
        </button>
        <button
          type="button"
          className="text"
          disabled={busy}
          onClick={() => {
            setVisible(false);
            toggle(!signup);
            say("");
          }}
        >
          {signup ? "Back to sign in" : "Create account"}
        </button>
      </form>
    </div>
  );
}
function Logo() {
  return (
    <div className="logo">
      <img src="/mark.svg" alt="" />
      FlowForge
    </div>
  );
}
const tabs = ["Overview", "Workflows", "Executions"];
const modes = ["AUTO", "SEQUENTIAL", "PARALLEL"].map((x) => [x, label(x)]);
const uri = encodeURIComponent;
function Console({ session, logout }) {
  const [page, go] = state(0),
    [flows, setFlows] = state(live ? [] : examples),
    [runs, setRuns] = state(() => (live ? [] : history())),
    [picked, pick] = state(""),
    [runId, inspect] = state(""),
    [modal, show] = state(null),
    [days, range] = state("7"),
    [query, search] = state(""),
    [filter, filterBy] = state("All"),
    [mode, switchMode] = state("AUTO"),
    [busy, wait] = state(false),
    [err, warn] = state(""),
    [loading, load] = state(live);
  const token = session?.accessToken;
  const chosen = flows.find((x) => x.id === picked) || flows[0],
    run = runs.find((r) => r.executionId === runId);
  const flow = run
    ? {
        id: run.workflowId,
        name: run.workflowName,
        tasks: (run.tasks || []).map((t) => ({
          id: t.taskId,
          name: t.taskName,
          type: t.taskType,
          dependencies: t.dependencies || [],
        })),
      }
    : chosen;
  const jobs = useRef(new Map()),
    seq = useRef(0);
  const visible = runs.filter(
    (r) => Date.now() - Date.parse(r.createdAt) < days * 86400000,
  );
  function change(n) {
    go(n);
    inspect("");
    search("");
    filterBy("All");
    show(null);
    warn("");
    window.scrollTo(0, 0);
  }
  function failure(e) {
    if (e.status === 401) logout();
    else warn(e.message);
  }
  async function action(fn) {
    if (busy) return;
    wait(true);
    warn("");
    try {
      await fn();
    } catch (e) {
      failure(e);
    } finally {
      wait(false);
    }
  }
  async function refresh() {
    const key = ++seq.current;
    try {
      const [wf, rs] = await Promise.all([
        api("/workflows", token),
        api("/executions", token),
      ]);
      if (key !== seq.current) return;
      setFlows(wf);
      setRuns(
        rs.sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)),
      );
    } catch (e) {
      failure(e);
    } finally {
      load(false);
    }
  }
  effect(() => {
    if (live) {
      refresh();
      const h = setInterval(() => {
        if (!document.hidden) refresh();
      }, 8000);
      return () => clearInterval(h);
    }
    const h = setInterval(() => {
      if (!jobs.current.size) return;
      const updated = new Map();
      for (const [key, j] of jobs.current) {
        const r = sample(
          j.w,
          key,
          Date.now() - Date.parse(j.start),
          j.mode,
          j.start,
        );
        updated.set(key, r);
        if (!active(r)) jobs.current.delete(key);
      }
      setRuns((old) => old.map((r) => updated.get(r.executionId) || r));
    }, 250);
    return () => clearInterval(h);
  }, []);
  const merge = (r) =>
    setRuns((old) =>
      [r, ...old.filter((x) => x.executionId !== r.executionId)].sort(
        (a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt),
      ),
    );
  effect(() => {
    if (!live || !runId) return;
    let disposed = false,
      timeout;
    async function poll() {
      try {
        const r = await api("/executions/" + uri(runId), token);
        if (disposed) return;
        merge(r);
        if (active(r)) timeout = setTimeout(poll, 1500);
      } catch (e) {
        if (!disposed) failure(e);
      }
    }
    poll();
    return () => {
      disposed = true;
      clearTimeout(timeout);
    };
  }, [runId]);
  function open(r) {
    inspect(r.executionId);
    window.scrollTo(0, 0);
  }
  function launch() {
    action(async () => {
      let r;
      if (live) {
        const receipt = await api(
          "/workflows/" + uri(chosen.id) + "/execute-async?mode=" + mode,
          token,
          {},
        );
        r = {
          ...receipt,
          workflowName: chosen.name,
          status: "PENDING",
          tasks: [],
          createdAt: new Date().toISOString(),
        };
      } else {
        const key = id(),
          start = new Date().toISOString();
        jobs.current.set(key, { w: chosen, start, mode });
        r = sample(chosen, key, 0, mode, start);
      }
      seq.current++;
      merge(r);
      show(null);
      open(r);
    });
  }
  function cancel() {
    action(async () => {
      if (live) {
        await api("/executions/" + uri(runId) + "/cancel", token, {});
        merge(await api("/executions/" + uri(runId), token));
      } else {
        jobs.current.delete(runId);
        merge({
          ...run,
          status: "CANCELLED",
          tasks: run.tasks.map((t) =>
            active(t) ? { ...t, status: "CANCELLED" } : t,
          ),
        });
      }
      show(null);
    });
  }
  function save(w) {
    action(async () => {
      const result = live ? await api("/workflows", token, w) : w;
      seq.current++;
      setFlows((old) => [result, ...old.filter((x) => x.id !== result.id)]);
      change(0);
      pick(result.id);
    });
  }
  const find = (s) => (s || "").toLowerCase().includes(query.toLowerCase());
  const error = err && (
    <div role="alert" className="error">
      <TriangleAlert />
      {err}
      <button onClick={() => warn("")}>
        <X />
      </button>
    </div>
  );
  const newBtn = (
    <button className="primary" onClick={() => show("create")}>
      <Plus />
      New workflow
    </button>
  );
  const graph = flow && (
    <section className="card graph">
      <div className="bar">
        <div className="row">
          {run ? (
            <h2>Task graph</h2>
          ) : (
            <Select
              icon={GitBranch}
              title="Select workflow"
              value={chosen.id}
              set={pick}
              items={flows.map((x) => [x.id, x.name])}
            />
          )}
          <span className="count">{flow.tasks.length} tasks</span>
        </div>
        {run ? (
          <Status s={run.status} />
        ) : (
          <button className="run" onClick={() => show("run")}>
            <Play />
            Run workflow
          </button>
        )}
      </div>
      {flow.tasks.length > 0 ? (
        <Graph
          key={flow.id}
          flow={flow}
          run={run}
          onPick={(t, r) => show({ t, r })}
        />
      ) : (
        <p className="empty">Waiting for task details…</p>
      )}
    </section>
  );
  return (
    <>
      <header>
        <div className="shell top">
          <Logo />
          <nav>
            {tabs.map((s, i) => {
              const Icon = [LayoutDashboard, Workflow, History][i];
              return (
                <button
                  key={s}
                  className={page === i ? "selected" : ""}
                  onClick={() => change(i)}
                >
                  <Icon />
                  {s}
                </button>
              );
            })}
          </nav>
          <div className="row account">
            {live ? (
              <>
                <span>{session.user.email}</span>
                <button onClick={logout} aria-label="Sign out">
                  <LogOut />
                </button>
              </>
            ) : (
              <>
                <button className="demo" onClick={() => show("demo")}>
                  <i />
                  Demo mode
                </button>
                <span className="avatar">FF</span>
              </>
            )}
          </div>
        </div>
      </header>
      <main className="shell">
        {!modal && error}
        {run ? (
          <>
            <button className="text" onClick={() => inspect("")}>
              <ArrowLeft />
              Back to {tabs[page].toLowerCase()}
            </button>
            <div className="title">
              <div>
                <h1>{flow.name}</h1>
                <code>{runId}</code>
              </div>
              {active(run) && (
                <button onClick={() => show("cancel")}>
                  <CircleStop />
                  Cancel run
                </button>
              )}
            </div>
            {graph}
            <section className="card">
              <div className="bar">
                <h2>Task attempts</h2>
                <b>{dur(run.durationMs)}</b>
              </div>
              {run.errorMessage && <p className="error">{run.errorMessage}</p>}
              {run.tasks.map((t, i) => (
                <button
                  key={t.taskId}
                  className="entry"
                  onClick={() => show({ t: flow.tasks[i], r: t })}
                >
                  <b>{t.taskName}</b>
                  <span>{t.retryCount || 0} retries</span>
                  <span>{dur(t.durationMs)}</span>
                  <Status s={t.status} />
                  <ChevronRight />
                </button>
              ))}
            </section>
          </>
        ) : (
          <>
            <div className="title">
              <h1>{tabs[page]}</h1>
              <div className="row">
                {page === 0 && (
                  <Select
                    title="Time range"
                    icon={CalendarDays}
                    value={days}
                    set={range}
                    items={["1", "7", "30"].map((d) => [
                      d,
                      d === "1" ? "Last 24 hours" : "Last " + d + " days",
                    ])}
                  />
                )}
                {newBtn}
              </div>
            </div>
            {loading ? (
              <p>Loading workspace…</p>
            ) : page === 0 ? (
              <>
                <Metrics runs={visible} days={Number(days)} />
                {graph || (
                  <section className="card empty">
                    Create your first workflow to see its task graph.
                  </section>
                )}
                <Runs
                  runs={visible.slice(0, 5)}
                  open={open}
                  all={() => change(2)}
                />
              </>
            ) : (
              <>
                <div className="row tools">
                  <label className="search">
                    <Search />
                    <input
                      placeholder={"Search " + tabs[page].toLowerCase()}
                      value={query}
                      onChange={(e) => search(e.target.value)}
                    />
                  </label>
                  {page === 2 && (
                    <Select
                      title="Filter status"
                      value={filter}
                      set={filterBy}
                      items={["All", ...new Set(runs.map((r) => r.status))].map(
                        (x) => [x, x === "All" ? "All statuses" : label(x)],
                      )}
                    />
                  )}
                </div>
                {page === 1 ? (
                  <section className="card">
                    <div className="bar">
                      <h2>Workflow library</h2>
                    </div>
                    {flows
                      .filter((w) => find(w.name) || find(w.id))
                      .map((w) => (
                        <button
                          className="entry"
                          key={w.id}
                          onClick={() => {
                            pick(w.id);
                            change(0);
                          }}
                        >
                          <Workflow />
                          <b>{w.name}</b>
                          {w.tasks.length} tasks
                          <ChevronRight />
                        </button>
                      ))}
                    {!flows.some((w) => find(w.name) || find(w.id)) && (
                      <p className="empty">No matching workflows.</p>
                    )}
                  </section>
                ) : (
                  <Runs
                    runs={runs.filter(
                      (r) =>
                        (filter === "All" || r.status === filter) &&
                        (find(r.workflowName) ||
                          find(r.executionId) ||
                          find(r.workflowId)),
                    )}
                    open={open}
                  />
                )}
              </>
            )}
          </>
        )}
      </main>
      {modal && (
        <Modal
          title={
            {
              create: "New workflow",
              run: "Run workflow",
              cancel: "Cancel execution?",
              demo: "Demo workspace",
            }[modal] || modal.t?.name
          }
          close={() => {
            show(null);
            warn("");
          }}
        >
          {error}
          {modal === "demo" ? (
            <article>
              Sample data only. Changes last until you reload this tab. Runs
              simulate task dependencies and cancellation locally. Retry and
              timeout settings are saved in memory for inspection. The live
              engine enforces them.
            </article>
          ) : modal === "create" ? (
            <Editor save={save} busy={busy} />
          ) : modal === "cancel" ? (
            <article>
              <p>Stop this execution of {flow.name}?</p>
              <button disabled={busy} className="primary" onClick={cancel}>
                Confirm cancellation
              </button>
            </article>
          ) : modal === "run" ? (
            <article>
              <b>{chosen.name}</b>
              <p>
                {live
                  ? "Start an asynchronous run."
                  : "Simulate this workflow in your browser."}
              </p>
              <Select
                title="Execution mode"
                value={mode}
                set={switchMode}
                items={modes}
              />
              <button className="primary" disabled={busy} onClick={launch}>
                <Play />
                Start run
              </button>
            </article>
          ) : (
            <article>
              <code>
                {modal.t.id} · {modal.t.type}
              </code>
              <p>
                Depends on {modal.t.dependencies.join(", ") || "no other tasks"}
              </p>
              {modal.r ? (
                <>
                  <Status s={modal.r.status} />
                  <p>Retry delay {modal.r.totalRetryDelayMs || 0} ms</p>
                  {modal.r.attempts?.map((a) => (
                    <p key={a.attemptNumber}>
                      Attempt {a.attemptNumber} ·{" "}
                      {a.successful ? "Successful" : a.failureType} ·{" "}
                      {a.retryDelayMs} ms delay
                    </p>
                  ))}
                  {modal.r.errorMessage}
                  <pre>{JSON.stringify(modal.r.result, null, 2)}</pre>
                </>
              ) : (
                <p>
                  Maximum attempts {modal.t.resilience?.maxAttempts || 1} ·
                  Timeout{" "}
                  {modal.t.resilience?.timeoutMs
                    ? modal.t.resilience.timeoutMs + " ms"
                    : "disabled"}
                </p>
              )}
            </article>
          )}
        </Modal>
      )}
    </>
  );
}
function App() {
  const [session, enter] = state(null);
  return live && !session ? (
    <Login enter={enter} />
  ) : (
    <Console session={session} logout={() => enter(null)} />
  );
}
createRoot(document.getElementById("root")).render(<App />);
