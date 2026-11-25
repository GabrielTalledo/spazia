// INV-14 · SPEC-007 R13, R14, R15, R16, R19 · Aislamiento de red del conjunto `environment` (sin NAT, base no pública,
// entrada solo desde la lista de prefijos de la CDN, instancia endurecida, rol con mínimo privilegio).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/infra/INV-14_R13-R16_environment-network-isolation.spec.ts
// Sin nube ni OpenTofu: lee el HCL de infra/tofu/environment (comentarios descartados) y afirma la intención de la SPEC.
// Reconoce las formas equivalentes de declarar reglas (en línea, aws_vpc_security_group_*_rule, aws_security_group_rule).
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

const ENV_DIR = join(import.meta.dirname, "..", "..", "..", "infra", "tofu", "environment");
const SRC = readdirSync(ENV_DIR).filter((f) => f.endsWith(".tf")).map((f) => readFileSync(join(ENV_DIR, f), "utf-8")).join("\n")
  .replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*(#|\/\/).*$/gm, "");

type Blk = { type: string; name: string; body: string };
function balanced(s: string, open: number): number {
  const pair: Record<string, string> = { "{": "}", "[": "]", "(": ")" };
  const o = s[open], c = pair[o];
  let d = 0;
  for (let i = open; i < s.length; i++) { if (s[i] === o) d++; else if (s[i] === c && --d === 0) return i; }
  return s.length - 1;
}
function blocks(kind: string, typeRe = "[\\w]+"): Blk[] {
  const out: Blk[] = [];
  const re = new RegExp(`^\\s*${kind}\\s+"(${typeRe})"\\s+"([\\w-]+)"\\s*\\{`, "gm");
  for (let m; (m = re.exec(SRC)); ) {
    const open = SRC.indexOf("{", m.index + m[0].length - 1);
    out.push({ type: m[1], name: m[2], body: SRC.slice(open + 1, balanced(SRC, open)) });
  }
  return out;
}
function nested(body: string, name: string): string[] {
  const out: string[] = [];
  const re = new RegExp(`^\\s*${name}\\s*\\{`, "gm");
  for (let m; (m = re.exec(body)); ) { const o = body.indexOf("{", m.index); out.push(body.slice(o + 1, balanced(body, o))); }
  return out;
}
function attr(body: string, key: string): string | null {
  const m = new RegExp(`^\\s*${key}\\s*=\\s*`, "m").exec(body);
  if (!m) return null;
  const i = m.index + m[0].length;
  if ("[{(".includes(body[i])) return body.slice(i, balanced(body, i) + 1);
  return body.slice(i).split("\n")[0].trim();
}
const refsSg = (t: string | null) => [...(t ?? "").matchAll(/aws_security_group\.([\w-]+)/g)].map((m) => m[1]);

type Rule = { sg: string; dir: "in" | "out"; from: number; to: number; proto: string; cidrs: string[]; prefix: boolean; sgRefs: string[] };
const num = (v: string | null) => (v === null ? NaN : Number(v.replace(/"/g, "")));
function ruleFrom(sg: string, dir: "in" | "out", b: string, res: boolean): Rule {
  const cidrs = [...(attr(b, res ? "cidr_ipv4" : "cidr_blocks") ?? "").matchAll(/"([^"]+)"/g)].map((m) => m[1]);
  cidrs.push(...[...(attr(b, res ? "cidr_ipv6" : "ipv6_cidr_blocks") ?? "").matchAll(/"([^"]+)"/g)].map((m) => m[1]));
  const sgRefs = refsSg(attr(b, res ? "referenced_security_group_id" : "security_groups") ?? attr(b, "source_security_group_id"));
  return {
    sg, dir, from: num(attr(b, "from_port")), to: num(attr(b, "to_port")),
    proto: (attr(b, res ? "ip_protocol" : "protocol") ?? "").replace(/"/g, ""),
    cidrs, prefix: !!(attr(b, res ? "prefix_list_id" : "prefix_list_ids")), sgRefs,
  };
}
function allRules(): Rule[] {
  const out: Rule[] = [];
  for (const g of blocks("resource", "aws_security_group")) {
    for (const b of nested(g.body, "ingress")) out.push(ruleFrom(g.name, "in", b, false));
    for (const b of nested(g.body, "egress")) out.push(ruleFrom(g.name, "out", b, false));
  }
  for (const [t, dir] of [["aws_vpc_security_group_ingress_rule", "in"], ["aws_vpc_security_group_egress_rule", "out"]] as const) {
    for (const r of blocks("resource", t)) out.push(ruleFrom(refsSg(attr(r.body, "security_group_id"))[0] ?? "?", dir, r.body, true));
  }
  for (const r of blocks("resource", "aws_security_group_rule")) {
    out.push(ruleFrom(refsSg(attr(r.body, "security_group_id"))[0] ?? "?", /egress/.test(attr(r.body, "type") ?? "") ? "out" : "in", r.body, false));
  }
  return out;
}
const ports = (r: Rule) => (r.proto === "-1" || r.proto === "all" ? [-1] : r.from === r.to ? [r.from] : [r.from, r.to]);
const OPEN = ["0.0.0.0/0", "::/0"];

const coreSgs = () => [...new Set(blocks("resource", "aws_launch_template").flatMap((b) => refsSg(b.body)))];
const dbSgs = () => [...new Set(blocks("resource", "aws_db_instance").flatMap((b) => refsSg(b.body)))];

test("INV-14 · R13 · sin NAT, sin API de entrada, sin balanceador ni extremos de interfaz", () => {
  const types = blocks("resource").map((b) => b.type);
  for (const bad of ["aws_nat_gateway", "aws_api_gateway_rest_api", "aws_apigatewayv2_api", "aws_lb", "aws_alb", "aws_elb", "aws_key_pair"]) {
    assert.ok(!types.includes(bad), `environment declara ${bad}, que la SPEC excluye (R13, R15)`);
  }
  for (const e of blocks("resource", "aws_vpc_endpoint")) {
    const t = (attr(e.body, "vpc_endpoint_type") ?? '"Gateway"').replace(/"/g, "");
    assert.equal(t, "Gateway", `el extremo ${e.name} es de tipo ${t}; R13 solo admite el extremo de enlace de S3`);
    assert.match(attr(e.body, "service_name") ?? "", /s3/, `el extremo ${e.name} no es de S3`);
  }
  assert.ok(!/nat_gateway_id|transit_gateway_id|network_interface_id/.test(SRC), "una ruta apunta a NAT, tránsito o interfaz de red");
  assert.ok(blocks("resource", "aws_vpc").length >= 1, "no hay VPC");
  assert.match(readFileSync(join(ENV_DIR, "variables.tf"), "utf-8"), /variable\s+"vpc_cidr"[\s\S]*?default\s*=\s*"10\.40\.0\.0\/16"/, "el CIDR por defecto no es 10.40.0.0/16");
});

test("INV-14 · R13 · las tablas de rutas de las subredes privadas no tienen ruta a Internet", () => {
  const priv = blocks("resource", "aws_route_table").filter((t) => /priv/i.test(t.name));
  assert.ok(priv.length >= 1, "no hay tablas de rutas privadas identificables (el nombre del recurso debe contener «private»)");
  for (const t of priv) assert.ok(!OPEN.some((c) => t.body.includes(c)), `la tabla privada ${t.name} tiene ruta a Internet`);
  for (const r of blocks("resource", "aws_route")) {
    const target = (attr(r.body, "route_table_id") ?? "");
    if (/priv/i.test(target)) assert.ok(!OPEN.some((c) => r.body.includes(c)), `la ruta ${r.name} da salida a una tabla privada`);
  }
  const subnets = blocks("resource", "aws_subnet");
  assert.ok(subnets.filter((s) => /priv/i.test(s.name)).length >= 1 && subnets.filter((s) => /pub/i.test(s.name)).length >= 1, "faltan subredes públicas o privadas");
});

test("INV-14 · R14 · el grupo del núcleo solo admite entrada desde la lista de prefijos de la CDN", () => {
  const core = coreSgs();
  assert.ok(core.length >= 1, "la plantilla del núcleo no referencia ningún grupo de seguridad");
  const rules = allRules();
  for (const r of rules.filter((x) => x.dir === "in")) {
    assert.ok(!r.cidrs.some((c) => OPEN.includes(c)), `el grupo ${r.sg} admite entrada desde Internet (${r.cidrs.join(",")})`);
    assert.notDeepEqual(ports(r), [-1], `el grupo ${r.sg} admite entrada en todos los puertos`);
  }
  assert.match(SRC, /com\.amazonaws\.global\.cloudfront\.origin-facing/, "no se usa la lista de prefijos gestionada de origen de la CDN");
  const ins = rules.filter((r) => r.dir === "in" && core.includes(r.sg));
  assert.ok(ins.length >= 1, "el grupo del núcleo no declara reglas de entrada");
  for (const r of ins) {
    assert.ok(r.prefix, `una regla de entrada del núcleo no usa la lista de prefijos`);
    assert.ok(r.cidrs.length === 0, "una regla de entrada del núcleo usa un CIDR");
    assert.ok([443, 80].includes(r.from) && r.from === r.to, `entrada del núcleo en un puerto no permitido (${r.from}-${r.to}); solo 443 y 80 (R30)`);
  }
  assert.ok(ins.some((r) => r.from === 443), "falta la entrada 443 del núcleo");
});

test("INV-14 · R14 · salida del núcleo: 443 a Internet y 5432 al grupo de la base; la base sin salida", () => {
  const rules = allRules(), core = coreSgs(), db = dbSgs();
  assert.ok(db.length >= 1 && !db.some((d) => core.includes(d)), "la base debe tener su propio grupo, distinto del núcleo");
  const out = rules.filter((r) => r.dir === "out" && core.includes(r.sg));
  for (const r of out) assert.ok(![-1].includes(ports(r)[0]) && r.proto !== "-1", "el núcleo tiene salida a todos los puertos");
  assert.ok(out.some((r) => r.from === 443 && r.to === 443), "falta la salida 443 del núcleo");
  assert.ok(out.some((r) => r.from === 5432 && r.to === 5432 && r.sgRefs.some((s) => db.includes(s))), "falta la salida 5432 del núcleo hacia el grupo de la base");
  for (const r of out.filter((x) => x.from !== 443)) assert.ok(r.from === 5432 && r.sgRefs.some((s) => db.includes(s)), `salida del núcleo no prevista (${r.from}-${r.to})`);
  const dbIn = rules.filter((r) => r.dir === "in" && db.includes(r.sg));
  assert.ok(dbIn.length >= 1, "la base no declara su entrada 5432");
  for (const r of dbIn) {
    assert.ok(r.from === 5432 && r.to === 5432, `la base admite el puerto ${r.from}-${r.to}`);
    assert.ok(r.cidrs.length === 0 && !r.prefix && r.sgRefs.some((s) => core.includes(s)), "la base solo admite entrada desde el grupo del núcleo");
  }
  assert.equal(rules.filter((r) => r.dir === "out" && db.includes(r.sg)).length, 0, "el grupo de la base declara salida");
});

test("INV-14 · R19 · la base no es pública, va cifrada, en subredes privadas y deja instantánea final", () => {
  const dbs = blocks("resource", "aws_db_instance");
  assert.ok(dbs.length >= 1, "no hay base declarada");
  for (const d of dbs) {
    assert.notEqual(attr(d.body, "publicly_accessible"), "true", "la base es pública");
    assert.match(attr(d.body, "storage_encrypted") ?? "", /true/, "la base no está cifrada");
    assert.match(attr(d.body, "engine") ?? "", /postgres/, "motor distinto de PostgreSQL");
    assert.notEqual(attr(d.body, "skip_final_snapshot"), "true", "la base omite la instantánea final");
    assert.ok(attr(d.body, "final_snapshot_identifier"), "la base no nombra su instantánea final");
    assert.ok(attr(d.body, "backup_retention_period"), "la base no fija la retención de respaldos");
    assert.notEqual(attr(d.body, "delete_automated_backups"), "true", "al retirar la base se borran los respaldos automáticos (R19 pide conservarlos)");
    assert.ok(attr(d.body, "snapshot_identifier"), "la base no puede restaurarse desde una instantánea (R26)");
    assert.doesNotMatch(d.body, /prevent_destroy\s*=\s*true/, "la base no puede llevar prevent_destroy: se retira por diseño (R25)");
  }
  for (const g of blocks("resource", "aws_db_subnet_group")) {
    const ids = attr(g.body, "subnet_ids") ?? "";
    assert.ok(/priv/i.test(ids) && !/pub/i.test(ids), `el grupo de subredes ${g.name} no usa solo subredes privadas`);
  }
});

test("INV-13 · R15 · plantilla y grupo del núcleo endurecidos y de tamaño fijo", () => {
  const lts = blocks("resource", "aws_launch_template"), asgs = blocks("resource", "aws_autoscaling_group");
  assert.ok(lts.length >= 1 && asgs.length >= 1, "faltan la plantilla o el grupo del núcleo");
  for (const l of lts) {
    const md = nested(l.body, "metadata_options")[0] ?? "";
    assert.match(attr(md, "http_tokens") ?? "", /required/, "IMDSv2 no es obligatorio");
    assert.equal(attr(md, "http_put_response_hop_limit"), "1", "el límite de saltos de IMDS no es 1");
    assert.equal(attr(l.body, "key_name"), null, "la instancia declara un par de llaves (sin SSH)");
    assert.match(attr(l.body, "instance_type") ?? "", /var\.instance_type|t4g\.small/, "tipo de instancia distinto de t4g.small");
    assert.match(nested(l.body, "credit_specification").join(""), /var\.cpu_credits|standard/, "créditos de CPU no standard");
    const bd = nested(l.body, "block_device_mappings").flatMap((b) => nested(b, "ebs"));
    assert.ok(bd.length >= 1, "falta el disco con cifrado declarado");
    for (const e of bd) {
      assert.match(attr(e, "encrypted") ?? "", /true/, "el disco no es cifrado");
      assert.match(attr(e, "delete_on_termination") ?? "", /true/, "el disco no se borra con la instancia");
    }
  }
  for (const a of asgs) {
    assert.equal(attr(a.body, "min_size"), attr(a.body, "max_size"), "mínimo y máximo del grupo difieren");
    assert.ok(!/target_group_arns|load_balancers|"ELB"/.test(a.body), "el grupo usa balanceador");
  }
});

test("INV-14 · R16 · el rol de la instancia: ningún `*` salvo una lista cerrada de acciones sin recurso", () => {
  // Acciones que la API de AWS no acota por recurso; cualquier otra con `*` incumple R16.
  const ALLOWED_STAR = new Set(["ecr:GetAuthorizationToken", "cloudwatch:PutMetricData", "ec2:DescribeAddresses", "ec2:DescribeInstances"].map((s) => s.toLowerCase()));
  const re = /\b(resources|Resource)\s*=\s*(\[[^\]]*\]|"[^"\n]*")/g;
  let seen = 0;
  for (let m; (m = re.exec(SRC)); ) {
    seen++;
    // objeto o bloque que contiene el recurso: retrocede hasta la `{` sin cerrar.
    let d = 0, s = m.index;
    for (; s > 0; s--) { if (SRC[s] === "}") d++; else if (SRC[s] === "{" && d-- === 0) break; }
    const scope = SRC.slice(s, balanced(SRC, s) + 1);
    // Solo las cadenas de la lista de acciones (`actions`/`Action`): el `"*"` de `resources` lo rige ALLOWED_STAR, no es una acción.
    const actLists = [...scope.matchAll(/\b(?:actions|Action)\s*=\s*(\[[^\]]*\]|"[^"\n]*")/g)].map((x) => x[1]);
    const acts = actLists.flatMap((l) => [...l.matchAll(/"([^"\n]+)"/g)].map((x) => x[1]));
    for (const a of acts) assert.ok(!/^\*$|:\*$/.test(a), `acción comodín ${a} en el rol`);
    if (/"\*"/.test(m[2])) {
      for (const a of acts) assert.ok(ALLOWED_STAR.has(a.toLowerCase()), `la acción ${a} se concede sobre Resource "*" (R16)`);
    }
  }
  assert.ok(seen >= 1, "no se encontraron declaraciones de política para el rol de la instancia");
  for (const m of SRC.matchAll(/parameter\/[^"\s)]*/g)) {
    assert.match(m[0], /^parameter\/tesis-spazia\/prod\//, `acceso a parámetros fuera de /tesis-spazia/prod/*: ${m[0]}`);
  }
  assert.ok(blocks("resource", "aws_iam_role").length >= 1 && /ec2\.amazonaws\.com/.test(SRC), "no hay rol asumible por la instancia");
  for (const a of blocks("resource", "aws_iam_role_policy_attachment")) {
    const arn = attr(a.body, "policy_arn") ?? "";
    assert.ok(!/Administrator|PowerUser|FullAccess/.test(arn), `política administrada demasiado amplia: ${arn}`);
  }
});
