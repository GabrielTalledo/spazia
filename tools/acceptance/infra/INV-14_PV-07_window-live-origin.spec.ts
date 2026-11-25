// INV-14 / INV-13 · PV-07 (h) y (j) · SPEC-007 R14, R19, R25, R30 · Comprobaciones EN VENTANA contra `prod` encendido.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// SOLO CON VENTANA ABIERTA (nube desplegada, PARADA B). Sin SPAZIA_WINDOW=1 todas se omiten.
//   SPAZIA_WINDOW=1 AWS_PROFILE=spazia-read SPAZIA_CDN_DOMAIN=<dXXXX.cloudfront.net> SPAZIA_ORIGIN_IP=<IP elástica> \
//     node --experimental-strip-types --test tools/acceptance/infra/INV-14_PV-07_window-live-origin.spec.ts
// Retiros reales del cierre (R25), con la ventana aún abierta y antes del `apply` de cierre, con el estado remoto y TF_VAR_alarm_cpu_credit_balance_min:
//   SPAZIA_WINDOW_PLAN=1 AWS_PROFILE=spazia-read node --experimental-strip-types --test <este archivo>
// Solo lectura: la instancia («403 sin cabecera») se comprueba a mano por Session Manager; ver .dev/lotes/LOTE-F1-03/escenarios.md.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const WINDOW = process.env.SPAZIA_WINDOW === "1";
const CDN = process.env.SPAZIA_CDN_DOMAIN ?? "";
const ORIGIN = process.env.SPAZIA_ORIGIN_IP ?? "";
const opt = { skip: WINDOW ? false : "requiere ventana abierta (SPAZIA_WINDOW=1)", timeout: 120_000 };

function aws(args: string[]): any {
  const r = spawnSync("aws", [...args, "--region", "us-east-1", "--output", "json"], { encoding: "utf-8", maxBuffer: 16 << 20 });
  assert.equal(r.status, 0, `aws ${args.slice(0, 2).join(" ")} falló: ${(r.stderr ?? "").split("\n").slice(-3).join(" ")}`);
  return JSON.parse(r.stdout || "{}");
}
async function probe(url: string, ms = 8000): Promise<{ ok: boolean; status?: number; err?: string }> {
  try {
    const res = await fetch(url, { signal: AbortSignal.timeout(ms), redirect: "manual" });
    return { ok: true, status: res.status };
  } catch (e) { return { ok: false, err: String((e as Error).cause ?? e) }; }
}

test("INV-14 · R17/R30 · la salud responde 200 por la CDN en HTTPS", opt, async () => {
  assert.ok(CDN, "falta SPAZIA_CDN_DOMAIN");
  const r = await probe(`https://${CDN}/api/v1/health`);
  assert.equal(r.status, 200, `salud por la CDN: ${JSON.stringify(r)}`);
  const http = await probe(`http://${CDN}/`);
  assert.ok(http.status === 301 || http.status === 302 || http.status === 308, `HTTP no redirige a HTTPS (R21): ${JSON.stringify(http)}`);
});

test("INV-14 · R14 · la IP del origen no responde desde Internet (80 ni 443)", opt, async () => {
  assert.ok(ORIGIN, "falta SPAZIA_ORIGIN_IP");
  for (const url of [`http://${ORIGIN}/`, `https://${ORIGIN}/`, `http://${ORIGIN}/api/v1/health`]) {
    const r = await probe(url);
    assert.equal(r.ok, false, `el origen respondió desde Internet en ${url} con ${r.status}`);
  }
});

test("INV-14 · R19 · PV-07 (j) · la base existe, no es pública y está cifrada", opt, () => {
  const dbs = aws(["rds", "describe-db-instances"]).DBInstances.filter((d: any) => /^tesis-spazia/.test(d.DBInstanceIdentifier));
  assert.equal(dbs.length, 1, `se esperaba una base tesis-spazia-*, hay ${dbs.length}`);
  const d = dbs[0];
  assert.equal(d.PubliclyAccessible, false, "la base es pública");
  assert.equal(d.StorageEncrypted, true, "la base no está cifrada");
  assert.equal(d.MultiAZ, false, "perfil P2: una sola zona");
  assert.equal(d.DBInstanceClass, "db.t4g.micro");
  assert.ok(d.BackupRetentionPeriod >= 7, `retención ${d.BackupRetentionPeriod} < 7`);
});

test("INV-14 · R13/R14 · ningún grupo de seguridad de Spazia admite entrada desde Internet; sin NAT", opt, () => {
  const sgs = aws(["ec2", "describe-security-groups", "--filters", "Name=group-name,Values=tesis-spazia-*"]).SecurityGroups;
  assert.ok(sgs.length >= 2, "se esperaban los grupos del núcleo y de la base");
  for (const g of sgs) for (const p of g.IpPermissions) {
    const open = [...p.IpRanges.map((x: any) => x.CidrIp), ...p.Ipv6Ranges.map((x: any) => x.CidrIpv6)].filter((c: string) => c === "0.0.0.0/0" || c === "::/0");
    assert.equal(open.length, 0, `${g.GroupName} admite entrada abierta en el puerto ${p.FromPort}`);
  }
  const nats = aws(["ec2", "describe-nat-gateways", "--filter", "Name=state,Values=pending,available"]).NatGateways
    .filter((n: any) => (n.Tags ?? []).some((t: any) => /tesis-spazia/.test(t.Value)));
  assert.equal(nats.length, 0, "existe una NAT de Spazia");
});

test("INV-13 · R25 · el plan con power_on=false solo retira lo previsto y nada protegido", { skip: process.env.SPAZIA_WINDOW_PLAN === "1" ? false : "requiere estado remoto (SPAZIA_WINDOW_PLAN=1)", timeout: 600_000 }, () => {
  const dir = mkdtempSync(join(tmpdir(), "spazia-plan-"));
  try {
    const env = join(ROOT, "infra", "tofu", "environment"), out = join(dir, "off.plan");
    const p = spawnSync("tofu", ["plan", "-input=false", "-lock=false", "-var", "power_on=false", `-out=${out}`], { cwd: env, encoding: "utf-8", maxBuffer: 32 << 20 });
    assert.equal(p.status, 0, `tofu plan falló: ${(p.stderr ?? "").split("\n").slice(-5).join(" ")}`);
    const s = spawnSync("tofu", ["show", "-json", out], { cwd: env, encoding: "utf-8", maxBuffer: 128 << 20 });
    const changes = (JSON.parse(s.stdout).resource_changes ?? []) as any[];
    const deletes = changes.filter((c) => c.change.actions.includes("delete"));
    const EXPECTED = /^(aws_db_instance|aws_autoscaling_group|aws_launch_template|aws_eip|aws_cloudfront_distribution|aws_cloudfront_origin_access_control|aws_wafv2_web_acl|aws_cloudwatch_metric_alarm|aws_ssm_parameter|aws_iam_instance_profile|aws_iam_role|aws_iam_role_policy|aws_iam_role_policy_attachment|aws_s3_bucket_policy|aws_eip_association)$/;
    for (const d of deletes) {
      assert.match(d.type, EXPECTED, `el plan apagado retira un tipo no previsto: ${d.address}`);
      const tags = { ...(d.change.before?.tags ?? {}), ...(d.change.before?.tags_all ?? {}) };
      assert.notEqual(tags["spazia:protected"], "true", `el plan apagado retira un recurso protegido: ${d.address}`);
    }
    for (const c of changes.filter((x) => /^aws_(vpc|subnet|security_group|vpc_endpoint|route_table)$/.test(x.type))) {
      assert.ok(!c.change.actions.includes("delete"), `el plan apagado retira la red: ${c.address}`);
    }
    assert.ok(deletes.some((d) => d.type === "aws_db_instance"), "el plan apagado no retira la base (¿ventana cerrada ya?)");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
