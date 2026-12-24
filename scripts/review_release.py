"""Review the staged FlowForge release and local history. Print aggregate results only."""
import argparse
import json
import os
from pathlib import Path, PurePosixPath
import shutil
import subprocess as sp
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
IMAGE = ("ghcr.io/gitleaks/gitleaks@sha256:"
         "c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f")


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def run(cmd, cwd=ROOT, env=None):
    return sp.run(cmd, cwd=cwd, env=env, stdout=sp.PIPE, stderr=sp.STDOUT)


def git(*args, cwd=ROOT):
    result = run(["git", *args], cwd)
    require(result.returncode == 0, f"Git {args[0]} failed. Check the repository and index.")
    return result.stdout.decode("utf-8", "surrogateescape").rstrip("\n")


def check_paths():
    require(Path(git("rev-parse", "--show-toplevel")).resolve() == ROOT, "Wrong repository root.")
    require(git("rev-parse", "--is-shallow-repository") == "false",
            "Shallow clone. Review from a complete local clone.")
    require(not git("diff", "--name-only", "-z"), "Unstaged changes. Inspect git status --short.")
    require(not git("ls-files", "--others", "--exclude-standard", "-z"),
            "Untracked files. Review git status --short and stage only intended files.")
    tracked = git("ls-files", "--stage", "-z").split("\0")
    count = 0
    for entry in filter(None, tracked):
        meta, name = entry.split("\t", 1)
        mode, _, stage = meta.split()
        require(mode in ("100644", "100755") and stage == "0",
                "Review unmerged entries, symlinks or submodules separately.")
        path = PurePosixPath(name.lower())
        private = (path.name == ".env" or
                   (path.name.startswith(".env.") and path.name != ".env.example")
                   or path.suffix in {".pem", ".key", ".p12", ".pfx", ".jks", ".keystore"}
                   or path.name in {"settings.json", "credentials.json", "id_rsa", "id_ed25519"})
        generated = bool(set(path.parts) & {".vercel", "node_modules", "__pycache__"})
        require(not private and not generated and not name.startswith(("target/", "frontend/dist/")),
                f"Review tracked private or generated path: {name!r}")
        count += 1
    for path in (".env", ".env.local", "frontend/.env.local", "frontend/.vercel/project.json",
                 "frontend/dist/index.html", "frontend/node_modules/example", "target/local.log"):
        require(run(["git", "check-ignore", "-q", "--no-index", "--", path]).returncode == 0,
                "Missing ignore rule for " + path)
    print(f"OK - {count} tracked files, index and ignore rules", flush=True)
    return git("write-tree")


def snapshot(temp):
    source, history = temp / "source", temp / "history"
    source.mkdir()
    git("checkout-index", "--all", "--prefix=" + source.as_posix() + "/")
    # Import local refs into a disposable repo. Do not mount the user's .git or .env.
    git("init", "--quiet", str(history))
    git("fetch", "--quiet", "--no-tags", "--no-recurse-submodules", str(ROOT),
        "+refs/*:refs/review/*", "HEAD:refs/review-head/commit", cwd=history)
    git("symbolic-ref", "HEAD", "refs/heads/review", cwd=history)
    git("update-ref", "refs/heads/review", "refs/review-head/commit", cwd=history)
    require(git("rev-list", "--count", "--all", "HEAD") ==
            git("rev-list", "--count", "--all", cwd=history),
            "Incomplete local ref copy. Retry after Git activity stops.")
    return source, history


def scan(path, kind, label, native):
    args = [kind, "--redact=100", "--exit-code=10", "--no-banner"]
    if kind == "git":
        args.append("--log-opts=--all --full-history -m")
    if native:
        command = ["gitleaks", *args, str(path)]
    else:
        command = ["docker", "run", "--rm", "--network", "none",
                   "-e", "GIT_CONFIG_COUNT=1", "-e", "GIT_CONFIG_KEY_0=safe.directory",
                   "-e", "GIT_CONFIG_VALUE_0=/scan", "-v", f"{path}:/scan:ro",
                   IMAGE, *args, "/scan"]
    result = run(command, cwd=path.parent)
    require(result.returncode != 10,
            "Gitleaks flagged " + label + ". Stop before pushing. Review matches privately.")
    require(result.returncode == 0,
            f"Gitleaks could not complete {label} (exit {result.returncode}). "
            "Check the scanner, Docker Desktop and folder sharing.")
    print("OK - Gitleaks found no matches in " + label, flush=True)


def check_deployment(source):
    front = source / "frontend"
    config = json.loads((front / "vercel.json").read_text(encoding="utf-8-sig"))
    routes = [r["destination"] for r in config["rewrites"] if r["source"] == "/api/v1/:path*"]
    require(routes == ["https://flowforge-api-a0m8.onrender.com/api/v1/:path*"],
            "Confirm the production API rewrite destination.")
    headers = {r["source"]: {h["key"].lower(): h["value"].lower() for h in r["headers"]}
               for r in config["headers"]}
    cache = headers.get("/api/v1/:path*", {}).get("cache-control", "")
    require({"private", "no-store"} <= {item.strip() for item in cache.split(",")},
            "Review the Vercel API cache policy.")
    global_headers = headers.get("/(.*)", {})
    directives = {s.strip() for s in global_headers.get("content-security-policy", "").split(";")}
    require({"connect-src 'self'", "frame-ancestors 'none'", "base-uri 'none'"} <= directives
            and global_headers.get("x-content-type-options") == "nosniff",
            "Review the Vercel content security policy and nosniff header.")
    dockerfile = (source / "deploy/Dockerfile").read_text(encoding="utf-8-sig")
    require("USER 10001:10001" in dockerfile and "--spring.profiles.active=postgres,jwt" in dockerfile,
            "Review the runtime user and JWT profile in deploy/Dockerfile.")
    print("OK - Expected proxy, headers, container user and JWT profile found in source", flush=True)


def verify(source, native):
    def step(name, args, folder=ROOT, env=None):
        print("Running " + name + "...", flush=True)
        result = run(args, folder, env)
        require(result.returncode == 0, name + " failed. Run this locally for details: " +
                " ".join(args) + " (in " + folder.name + ").")
        print("OK - " + name, flush=True)
        return result.stdout

    npm = "npm.cmd" if os.name == "nt" else "npm"
    front = source / "frontend"
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith("VITE_")}
    env["VITE_LIVE"] = "true"
    step("frontend install", [npm, "ci", "--no-audit", "--no-fund"], front, env)
    step("frontend tests", [npm, "test"], front, env)
    step("live frontend build", [npm, "run", "build"], front, env)
    scan(front / "dist", "dir", "fresh frontend build", native)
    wrapper = [".\\mvnw.cmd"] if os.name == "nt" else ["sh", "./mvnw"]
    step("Maven verification", [*wrapper, "-B", "-ntp", "clean", "verify"])
    output = step("Surefire summary", [sys.executable, "-B", "scripts/ci_report.py"])
    for line in output.decode(errors="replace").splitlines():
        if line.startswith("Tests run:"):
            print(line)
    step("JWT, ownership, role changes and restart", [
        sys.executable, "-B", "-u", "scripts/verify_flowforge_security.py"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--native", action="store_true", help="use installed Gitleaks v8 instead of Docker")
    parser.add_argument("--verify", action="store_true", help="also build and run frontend and backend checks")
    args = parser.parse_args()
    tree = check_paths()
    if not args.native or args.verify:
        require(run(["docker", "info", "--format", "{{.ServerVersion}}"]).returncode == 0,
                "Start Docker Desktop in Linux container mode.")
    with tempfile.TemporaryDirectory(prefix="flowforge-review-") as tmp:
        source, history = snapshot(Path(tmp))
        check_deployment(source)
        scan(history, "git", "local Git history", args.native)
        scan(source, "dir", "staged snapshot", args.native)
        if args.verify:
            verify(source, args.native)
    require(tree == git("write-tree") and not git("diff", "--name-only", "-z"),
            "Tracked files changed during review. Inspect git status and repeat.")
    name = "Repository and verification checks" if args.verify else "Repository checks only"
    print(f"PASS - {name} for staged tree {tree[:12]}. Review hosting settings separately.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, KeyError) as failure:
        sys.exit("Review stopped: " + str(failure))
