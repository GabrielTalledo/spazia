"""Reemite las sesiones de prueba SD-11 en la instancia (documento SSM del entorno) y limpia la caché de `lib`.
Nunca imprime ni guarda sesiones. Una sesión de admin recién emitida cuenta como TOTP reciente (≤ 10 min)."""
import json, os, subprocess, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

ENV = dict(os.environ, MSYS_NO_PATHCONV="1", AWS_PAGER="")
AWS = ["aws", "--profile", "spazia-deploy", "--region", "us-east-1"]


def _instance():
    out = subprocess.run(AWS + ["ec2", "describe-instances", "--filters", "Name=tag:Name,Values=tesis-spazia-prod-core",
                                "Name=instance-state-name,Values=running", "--query", "Reservations[].Instances[].InstanceId",
                                "--output", "text"], capture_output=True, text=True, env=ENV).stdout.split()
    return out[0]


def _modified(role):
    return subprocess.run(AWS + ["ssm", "describe-parameters", "--parameter-filters",
                                 f"Key=Name,Values=/tesis-spazia/prod/test-sessions/{role}", "--query",
                                 "Parameters[0].LastModifiedDate", "--output", "text"], capture_output=True, text=True, env=ENV).stdout.strip()


def reissue(roles=("admin",), admin_only=True, timeout=120):
    before = {r: _modified(r) for r in roles}
    subprocess.run(AWS + ["ssm", "send-command", "--instance-ids", _instance(), "--document-name",
                          "tesis-spazia-prod-issue-test-sessions", "--parameters",
                          json.dumps({"adminOnly": ["true" if admin_only else "false"], "roles": [",".join(roles)]}),
                          "--comment", "qa-02 reemision SD-11", "--query", "Command.CommandId", "--output", "text"],
                   capture_output=True, text=True, env=ENV, check=True)
    t0 = time.time()
    while time.time() - t0 < timeout:
        time.sleep(5)
        if all(_modified(r) != before[r] for r in roles):
            for r in roles: lib._tokens.pop(r, None)
            return True
    raise SystemExit("reemisión de sesiones sin efecto en %ss" % timeout)


if __name__ == "__main__":
    roles = tuple(sys.argv[1].split(",")) if len(sys.argv) > 1 else ("admin",)
    reissue(roles, admin_only=roles == ("admin",))
    print("reemitidas:", ",".join(roles))
