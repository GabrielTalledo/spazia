"""psql en la instancia por SSM con el mecanismo de la propia instancia (db-lib.sh); la contraseña nunca sale de ella."""
import json
import base64
import subprocess
import os
import time
ENV=dict(os.environ,MSYS_NO_PATHCONV="1",AWS_PAGER="")
AWS=["aws","--profile","spazia-deploy","--region","us-east-1"]
def instance():
    return subprocess.run(AWS+["ec2","describe-instances","--filters","Name=tag:Name,Values=tesis-spazia-prod-core","Name=instance-state-name,Values=running","--query","Reservations[].Instances[].InstanceId","--output","text"],capture_output=True,text=True,env=ENV).stdout.split()[0]
def run(sql):
    b=base64.b64encode(sql.encode()).decode()
    script=("set -euo pipefail\n. /usr/local/lib/spazia/db-lib.sh\nW=$(mktemp -d /run/spazia/qa.XXXXXX); trap 'rm -rf \"$W\"' EXIT; umask 077\n"
      "aws ssm get-parameter --name \"$PARAMETER_PATH/db/owner-password\" --with-decryption --query Parameter.Value --output text > \"$W/owner.pw\"\n"
      "write_pgpass \"$W/owner.pgpass\" spazia_owner \"$W/owner.pw\"\n"
      f"echo {b} | base64 -d > \"$W/q.sql\"\n"
      "run_psql \"$W/owner.pgpass\" spazia_owner -v ON_ERROR_STOP=1 -f \"$W/q.sql\" 2>&1\n")
    i=instance()
    cid=subprocess.run(AWS+["ssm","send-command","--instance-ids",i,"--document-name","AWS-RunShellScript","--parameters",json.dumps({"commands":["bash -c \"$(echo "+base64.b64encode(script.encode()).decode()+" | base64 -d)\""]}),"--comment","qa PV-08 verdad terreno","--query","Command.CommandId","--output","text"],capture_output=True,text=True,env=ENV,check=True).stdout.strip()
    for _ in range(40):
        time.sleep(3)
        r=subprocess.run(AWS+["ssm","get-command-invocation","--command-id",cid,"--instance-id",i,"--output","json"],capture_output=True,text=True,env=ENV)
        if r.returncode: continue
        j=json.loads(r.stdout)
        if j["Status"] not in ("Pending","InProgress","Delayed"):
            return j["Status"],j["StandardOutputContent"],j["StandardErrorContent"][:400]
    return "timeout","",""
