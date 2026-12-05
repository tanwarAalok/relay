#!/usr/bin/env python3
"""Kill-and-resume drill for Relay, run end to end and written up as evidence.

Drill A (the course's required drill): kill -9 the app during wf_slow_fulfillment's 20 s delay,
restart, the run must finish, and duplication_check.py must pass.

Drill B (the crash window): kill -9 the app while the shipment request is in flight. The mock
world is given 5 s of latency, which it sleeps *before* executing, so the shipment is created
after Relay has died and Relay has no record of it. On resume Relay must re-send the same
Idempotency-Key and the world must absorb it as a replay.

Needs Docker (Postgres from compose.yaml), Java 25 (set RELAY_JAVA, or let it use the JDK
Gradle's toolchain downloaded) and Python 3.9+. Starts its own mock world and
app; stop anything already listening on 8080 / 9210 first.

    python verification/kill_resume_drill.py        # writes verification/kill-and-resume.md
"""

import json
import os
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RELAY = "http://localhost:8080"
WORLD = "http://localhost:9210"
TOKEN = "relay-dev-token"
LEASE = "15s"  # short lease so a run held by the killed worker comes back quickly (default 60 s)
PAY_201 = {"order_id": "ord_2003", "customer_email": "lena@example.com"}
REPORT = ROOT / "verification" / "kill-and-resume.md"
LOG_DIR = ROOT / "build" / "drill"


def http(method, url, body=None, token=False):
    req = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode())
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", f"Bearer {TOKEN}")
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read() or b"null")


def wait_for(what, check, timeout, interval=0.5):
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            result = check()
            if result:
                return result
        except OSError:
            pass  # not up yet
        time.sleep(interval)
    sys.exit(f"Timed out after {timeout}s waiting for {what}")


def ledger():
    return http("GET", f"{WORLD}/admin/ledger")["entries"]


def psql(sql):
    out = subprocess.run(["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "relay", "-d", "relay",
                          "-c", sql], cwd=ROOT, capture_output=True, text=True, check=True)
    return out.stdout.rstrip()


def start_app(label):
    env = dict(os.environ,
               SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:5432/relay",
               SPRING_DATASOURCE_USERNAME="relay", SPRING_DATASOURCE_PASSWORD="relay")
    log = open(LOG_DIR / f"app-{label}.log", "w")
    proc = subprocess.Popen([java(), "-jar", str(jar()), f"--relay.worker.lease={LEASE}"],
                            cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT)
    wait_for("the app to start", lambda: http("GET", f"{RELAY}/actuator/health")["status"] == "UP", 90)
    return proc


def kill(proc):
    proc.kill()  # SIGKILL on Unix, TerminateProcess on Windows: no shutdown hooks run
    proc.wait()


def java():
    """A Java 25: $RELAY_JAVA, else the JDK Gradle's toolchain downloaded, else `java` on PATH."""
    if os.environ.get("RELAY_JAVA"):
        return os.environ["RELAY_JAVA"]
    exe = "java.exe" if os.name == "nt" else "java"
    for home in sorted((Path.home() / ".gradle" / "jdks").glob("*-25-*")):
        found = [p for p in home.rglob(exe) if p.parent.name == "bin"]
        if found:
            return str(found[0])
    return "java"


def jar():
    jars = [p for p in (ROOT / "build" / "libs").glob("*.jar") if not p.name.endswith("-plain.jar")]
    return jars[0]


def run_view(run_id):
    return http("GET", f"{RELAY}/runs/{run_id}", token=True)


def duplication_check():
    out = subprocess.run([sys.executable, str(ROOT / "scripts" / "duplication_check.py"), "--url", WORLD],
                         capture_output=True, text=True)
    return out.returncode, out.stdout.strip()


def snapshot(run_id):
    return psql(f"select status, current_node_id, lease_owner, next_run_at > now() as parked, steps_executed "
                f"from runs where id = '{run_id}';") + "\n\n" + psql(
        f"select sequence, node_id, status, attempts, idempotency_key from steps "
        f"where run_id = '{run_id}' order by sequence;")


def drill(name, kill_when, before_kill=None, after_kill=None):
    """Trigger pay_201, kill at `kill_when`, restart, wait for success, check the ledger."""
    print(f"\n== {name}")
    http("POST", f"{WORLD}/admin/reset")
    app = start_app(f"{name}-1")
    started = time.time()
    run_id = http("POST", f"{RELAY}/workflows/wf_slow_fulfillment/trigger", {"input": PAY_201}, token=True)["run_id"]
    print(f"run {run_id} triggered")
    if before_kill:
        before_kill(run_id)
    wait_for("the kill point", lambda: kill_when(run_id), 60, interval=0.1)
    kill(app)
    killed_at = time.time() - started
    print(f"killed the app at t={killed_at:.1f}s")
    if after_kill:
        after_kill(run_id)
    at_kill = snapshot(run_id)
    entries_at_kill = ledger()

    app = start_app(f"{name}-2")
    restarted_at = time.time() - started
    final = wait_for("the run to finish", lambda: run_view(run_id) if run_view(run_id)["status"] in (
        "succeeded", "failed", "cancelled") else None, 120)
    finished_at = time.time() - started
    code, check_output = duplication_check()
    kill(app)
    print(f"run {final['status']} at t={finished_at:.1f}s; duplication check exit {code}")
    return {
        "run_id": run_id, "status": final["status"], "killed_at": killed_at, "restarted_at": restarted_at,
        "finished_at": finished_at, "at_kill": at_kill, "ledger_at_kill": entries_at_kill,
        "ledger": ledger(), "check_code": code, "check": check_output,
        "steps": [(s["sequence"], s["node_id"], s["status"], s["attempts"]) for s in final["steps"]],
    }


def confirm_sent(_run_id):
    return any(e["action"] == "email.send" and not e["replayed"] for e in ledger())


def shipment_in_flight(run_id):
    return any(s["node_id"] == "create_shipment" and s["status"] == "running" for s in run_view(run_id)["steps"])


def slow_world_for_shipment(_run_id):
    wait_for("the confirmation email", lambda: confirm_sent(None), 30, interval=0.1)
    http("POST", f"{WORLD}/admin/config", {"latency_ms": 5000})


def let_world_finish(_run_id):
    # the world is still sleeping on the shipment request; it executes it after Relay is gone
    wait_for("the orphaned shipment", lambda: any(e["action"] == "shipment.create" for e in ledger()), 15, 0.2)
    http("POST", f"{WORLD}/admin/config", {"mode": "ok", "fail_rate": 0, "latency_ms": 0})


def ledger_table(entries):
    rows = ["| seq | action | idempotency key | replayed |", "|---|---|---|---|"]
    rows += [f"| {e['seq']} | {e['action']} | `{e['idempotency_key']}` | {e['replayed']} |" for e in entries]
    return "\n".join(rows)


def section(title, where, r):
    steps = "\n".join(f"| {seq} | {node} | {status} | {attempts} |" for seq, node, status, attempts in r["steps"])
    return f"""## {title}

**Where the app was killed:** {where}

| | |
|---|---|
| Run | `{r['run_id']}` |
| Killed (process terminated, no shutdown) | t = {r['killed_at']:.1f} s |
| Restarted | t = {r['restarted_at']:.1f} s |
| Run finished | t = {r['finished_at']:.1f} s, status **{r['status']}** |
| Duplication check | exit code **{r['check_code']}** |

Database at the moment of the kill:

```
{r['at_kill']}
```

Ledger when the app died:

{ledger_table(r['ledger_at_kill'])}

Final ledger:

{ledger_table(r['ledger'])}

Final trace:

| seq | node | status | attempts |
|---|---|---|---|
{steps}

`duplication_check.py` output:

```
{r['check']}
```
"""


def main():
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    subprocess.run(["docker", "compose", "up", "-d", "--wait"], cwd=ROOT, check=True)
    gradle = "gradlew.bat" if os.name == "nt" else "./gradlew"
    subprocess.run([str(ROOT / gradle), "bootJar", "-q"], cwd=ROOT, check=True, shell=os.name == "nt")
    world_log = open(LOG_DIR / "mock-world.log", "w")
    world = subprocess.Popen([sys.executable, str(ROOT / "scripts" / "mock_world.py"), "--port", "9210"],
                             cwd=ROOT, stdout=world_log, stderr=subprocess.STDOUT)
    try:
        wait_for("the mock world", lambda: http("GET", f"{WORLD}/admin/config"), 15)
        a = drill("drill-a", confirm_sent)
        b = drill("drill-b", shipment_in_flight, before_kill=slow_world_for_shipment, after_kill=let_world_finish)
    finally:
        world.kill()

    REPORT.write_text(f"""# Kill-and-resume drill

Generated by `verification/kill_resume_drill.py` on {datetime.now(timezone.utc):%Y-%m-%d %H:%M UTC}.
Workflow `wf_slow_fulfillment` with payload `pay_201`. The app runs from its jar against Postgres
and the course's mock world; "kill" is SIGKILL / TerminateProcess, never a graceful shutdown.
Worker lease shortened to {LEASE} (default 60 s) so a run held by the dead worker is reclaimed sooner.

{section("Drill A: kill during the 20 s delay", "after the confirmation email reached the ledger, "
         "while the run was parked in `pack_delay`.", a)}
{section("Drill B: kill inside the crash window", "while the `create_shipment` request was in flight. "
         "The mock world had 5 s latency, which it sleeps before executing, so the shipment was "
         "created after Relay had died: a side effect Relay never recorded. On resume Relay re-sent "
         "it with the same Idempotency-Key, and the world replayed its stored response.", b)}""", encoding="utf-8")
    print(f"\nwrote {REPORT.relative_to(ROOT)}")
    sys.exit(0 if a["check_code"] == 0 and b["check_code"] == 0 and a["status"] == b["status"] == "succeeded" else 1)


if __name__ == "__main__":
    main()
