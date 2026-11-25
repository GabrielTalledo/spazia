// INV-06 / INV-15 / INV-16 · SPEC-007 R1 a R11 · Conjunto `persistent`: política IoT por nombre de cosa, reglas de ingesta,
// colas, depósitos, repositorio de imágenes, secreto de la cabecera y alarmas.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/infra/INV-06_R1-R11_persistent-iac.spec.ts
// Sin nube ni OpenTofu: lee el HCL de infra/tofu/persistent (comentarios descartados). Acepta formas equivalentes de declarar.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

const DIR = join(import.meta.dirname, "..", "..", "..", "infra", "tofu", "persistent");
// Las locales de una línea (`local.a` o `local.mapa.clave`) se sustituyen por su valor para que el escenario
// reconozca la misma intención aunque la IaC la declare mediante `locals` (cambio de forma, no de criterio).
function expandLocals(src: string): string {
  const defs = new Map<string, string>();
  for (const lm of src.matchAll(/^\s*locals\s*\{/gm)) {
    const open = src.indexOf("{", lm.index);
    let d = 0, end = src.length - 1;
    for (let i = open; i < src.length; i++) { if (src[i] === "{") d++; else if (src[i] === "}" && --d === 0) { end = i; break; } }
    const stack: (string | null)[] = [];
    for (const line of src.slice(open + 1, end).split("\n")) {
      const bare = line.replace(/"(?:[^"\\]|\\.)*"/g, '""');
      const km = /^\s*(\w+)\s*=\s*\{\s*$/.exec(bare);
      const sm = /^\s*(\w+)\s*=\s*(.+?)\s*$/.exec(line);
      if (sm && !stack.includes(null)) {
        const n = (c: RegExp) => (bare.match(c) ?? []).length;
        const q = /^"(.*)"$/.exec(sm[2]);
        const oneLine = n(/\(/g) === n(/\)/g) && n(/\[/g) === n(/\]/g) && n(/\{/g) === n(/\}/g) && !/^[\[{(]/.test(sm[2]);
        if (q) defs.set([...stack, sm[1]].join("."), q[1]);
        else if (oneLine) defs.set([...stack, sm[1]].join("."), sm[2]);
      }
      const opens = (bare.match(/\{/g) ?? []).length, closes = (bare.match(/\}/g) ?? []).length;
      const net = opens - closes;
      for (let i = 0; i < -net; i++) stack.pop();
      for (let i = 0; i < net; i++) stack.push(i === net - 1 && km ? km[1] : null);
    }
  }
  let out = src;
  for (let pass = 0; pass < 6; pass++) {
    for (const [k, v] of [...defs].sort((a, b) => b[0].length - a[0].length)) {
      const e = k.replace(/\./g, "\\.");
      out = out.replace(new RegExp(`\\$\\{local\\.${e}\\}`, "g"), () => v).replace(new RegExp(`local\\.${e}(?![\\w])`, "g"), () => v);
    }
  }
  return out;
}
const SRC = expandLocals(readdirSync(DIR).filter((f) => f.endsWith(".tf")).map((f) => readFileSync(join(DIR, f), "utf-8")).join("\n")
  .replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*(#|\/\/).*$/gm, ""));
// Un recurso con `for_each = local.mapa` declara una instancia por clave del mapa: se cuentan como los bloques literales.
function expandForEach(list: Blk[]): Blk[] {
  return list.flatMap((b) => {
    const fe = /for_each\s*=\s*local\.(\w+)\s*$/m.exec(b.body);
    const mp = fe && new RegExp(`^\\s*${fe[1]}\\s*=\\s*\\{`, "m").exec(SRC);
    if (!mp) return [b];
    const open = SRC.indexOf("{", mp.index + mp[0].length - 1);
    const inner = SRC.slice(open + 1, balanced(SRC, open));
    let d = 0; const keys: string[] = [];
    for (const line of inner.split("\n")) {
      const k = d === 0 ? /^\s*(\w+)\s*=\s*\{/.exec(line) : null;
      if (k) keys.push(k[1]);
      d += (line.match(/\{/g) ?? []).length - (line.match(/\}/g) ?? []).length;
    }
    return keys.map((k) => ({ ...b, name: k }));
  });
}

type Blk = { type: string; name: string; body: string };
function balanced(s: string, open: number): number {
  const pair: Record<string, string> = { "{": "}", "[": "]", "(": ")" };
  let d = 0;
  for (let i = open; i < s.length; i++) { if (s[i] === s[open]) d++; else if (s[i] === pair[s[open]] && --d === 0) return i; }
  return s.length - 1;
}
function blocks(kind: string, typeRe: string): Blk[] {
  const out: Blk[] = [];
  const re = new RegExp(`^\\s*${kind}\\s+"(${typeRe})"\\s+"([\\w-]+)"\\s*\\{`, "gm");
  for (let m; (m = re.exec(SRC)); ) {
    const open = SRC.indexOf("{", m.index + m[0].length - 1);
    out.push({ type: m[1], name: m[2], body: SRC.slice(open + 1, balanced(SRC, open)) });
  }
  return out;
}
const res = (t: string) => blocks("resource", t);
function attr(body: string, key: string): string | null {
  const m = new RegExp(`^\\s*${key}\\s*=\\s*`, "m").exec(body);
  if (!m) return null;
  const i = m.index + m[0].length;
  return "[{(".includes(body[i]) ? body.slice(i, balanced(body, i) + 1) : body.slice(i).split("\n")[0].trim();
}
const one = (t: string) => { const r = res(t); assert.ok(r.length >= 1, `persistent no declara ${t}`); return r; };
const protectedOk = (b: Blk) => {
  assert.match(b.body, /prevent_destroy\s*=\s*true/, `${b.type}.${b.name} sin prevent_destroy`);
  assert.match(b.body, /spazia:protected|protected/, `${b.type}.${b.name} sin la etiqueta spazia:protected`);
};

test("INV-06 · R1 · la política IoT se acota con el nombre de la cosa, sin `*`", () => {
  one("aws_iot_thing_type");
  const policies = one("aws_iot_policy");
  const text = policies.map((p) => p.body).join("\n") + [...SRC.matchAll(/data\s+"aws_iam_policy_document"\s+"[\w-]+"\s*\{/g)]
    .map((m) => SRC.slice(m.index, balanced(SRC, SRC.indexOf("{", m.index)) + 1)).filter((s) => /iot:/.test(s)).join("\n");
  assert.match(text, /iot:Connection\.Thing\.ThingName/, "la política IoT no usa la variable del nombre de la cosa conectada");
  assert.match(text, /iot:Connect/, "falta iot:Connect");
  assert.doesNotMatch(text, /["']\*["']/, "la política IoT contiene un recurso o acción `*`");
  assert.doesNotMatch(text, /iot:\*/, "la política IoT concede iot:*");
  for (const a of text.matchAll(/"(iot:[A-Za-z*]+)"/g)) {
    assert.ok(["iot:Connect", "iot:Publish", "iot:Subscribe", "iot:Receive"].includes(a[1]), `acción IoT no prevista: ${a[1]}`);
  }
  assert.ok(/clientid|client\/\$\{iot:Connection\.Thing\.ThingName\}|client\/\$\$\{iot:Connection\.Thing\.ThingName\}/.test(text), "Connect no se acota al cliente = nombre de la cosa");
  assert.match(SRC, /tesis-spazia-prod-node|tesis-spazia-\$\{var\.environment\}-node|\$\{local\.name_prefix\}-node/, "no se declara el tipo de cosa tesis-spazia-prod-node");
});

test("INV-06 · R2/R3 · reglas de ingesta y presencia hacia la cola, con acción de error a la DLQ", () => {
  const rules = one("aws_iot_topic_rule");
  assert.ok(rules.length >= 2, "se esperan al menos la regla de ingesta y la de presencia");
  const ingest = rules.find((r) => /clientid\(\)\s*=\s*topic\(\s*\d\s*\)/.test(r.body));
  assert.ok(ingest, "ninguna regla filtra con clientid() = topic(n) (INV-06)");
  assert.match(ingest.body, /2016-03-23/, "la regla de ingesta no usa SQL 2016-03-23");
  // El comodín `presence/+/+` o `presence/#` cubre conexión y desconexión; el evento sale del tópico (topic(4)).
  const presence = rules.find((r) => /\$aws\/events\/presence\/(connected|disconnected|\+|#)/.test(r.body));
  assert.ok(presence, "ninguna regla consume los eventos de presencia");
  assert.match(presence.body, /presence\/(connected|\+|#)/, "falta el evento de conexión");
  assert.match(SRC, /\$aws\/events\/presence\/disconnected|presence\/#|presence\/\+/, "falta el evento de desconexión");
  for (const r of [ingest, presence]) {
    assert.match(r.body, /\bsqs\s*\{/, `${r.name}: sin acción hacia la cola de ingesta`);
    const err = /error_action\s*\{[\s\S]*?\bsqs\s*\{[\s\S]*?queue_url\s*=\s*([^\n]+)/.exec(r.body);
    assert.ok(err, `${r.name}: sin acción de error hacia la cola`);
    assert.match(err[1], /dlq|dead|fail/i, `${r.name}: la acción de error no apunta a la DLQ`);
  }
});

test("INV-15 · R4 · colas: retención de 14 días, maxReceiveCount 5, cifrado, protegidas", () => {
  const q = one("aws_sqs_queue");
  assert.ok(q.length >= 2, "se esperan la cola y su DLQ");
  for (const b of q) {
    assert.match(attr(b.body, "message_retention_seconds") ?? "", /queue_retention_days|1209600/, `${b.name}: retención no ligada a 14 días`);
    assert.ok(/sqs_managed_sse_enabled\s*=\s*true|kms_master_key_id/.test(b.body), `${b.name}: sin cifrado en reposo`);
    protectedOk(b);
  }
  assert.match(SRC, /maxReceiveCount\s*=\s*var\.queue_max_receive_count|"maxReceiveCount"\s*[:=]\s*(5|var\.queue_max_receive_count)/, "sin redrive con maxReceiveCount");
});

test("R5/R6 · depósitos protegidos y cerrados al público; repositorio de imágenes inmutable", () => {
  const b = expandForEach(one("aws_s3_bucket"));
  assert.ok(b.length >= 4, `se esperan 4 depósitos (web, artefactos, respaldos, fotos); hay ${b.length}`);
  const pab = expandForEach(res("aws_s3_bucket_public_access_block"));
  assert.ok(pab.length >= b.length, "cada depósito requiere su bloqueo de acceso público");
  for (const p of pab) for (const k of ["block_public_acls", "block_public_policy", "ignore_public_acls", "restrict_public_buckets"]) {
    assert.match(attr(p.body, k) ?? "", /true/, `${p.name}: ${k} no es true`);
  }
  assert.ok(/aws:SecureTransport/.test(SRC), "ninguna política de depósito exige TLS (aws:SecureTransport)");
  assert.ok(/-web\b|web"/.test(SRC), "falta el depósito de la web");
  for (const key of ["backups", "photos"]) {
    const bk = b.find((x) => new RegExp(key.slice(0, 5), "i").test(x.name + x.body));
    assert.ok(bk, `falta el depósito de ${key}`);
    protectedOk(bk);
  }
  assert.ok(res("aws_s3_bucket_versioning").length >= 1 && res("aws_s3_bucket_server_side_encryption_configuration").length >= 1, "faltan versionado o cifrado");
  assert.match(SRC, /weekly_dumps_kept/, "el ciclo de vida de respaldos no usa weekly_dumps_kept");
  const ecr = one("aws_ecr_repository")[0];
  assert.match(attr(ecr.body, "image_tag_mutability") ?? "", /IMMUTABLE/, "las etiquetas del repositorio no son inmutables");
  assert.match(ecr.body, /scan_on_push\s*=\s*true/, "sin análisis al subir");
  assert.match(SRC, /image_versions_kept/, "el ciclo de vida del repositorio no conserva image_versions_kept");
});

test("R7 · secreto de la cabecera: dos valores cifrados en la IaC; los demás secretos no son recursos", () => {
  const params = res("aws_ssm_parameter");
  const edge = params.filter((p) => /edge\/origin-verify/.test(p.body));
  assert.ok(edge.length >= 1 && /SecureString/.test(edge.map((e) => e.body).join("")), "falta /tesis-spazia/prod/edge/origin-verify como SecureString");
  assert.ok(/random_password|random_(string|id|uuid)/.test(SRC) || res("random_password").length >= 1, "el secreto no se genera en la IaC");
  assert.match(SRC, /current/, "falta el valor vigente");
  assert.match(SRC, /next|siguiente/i, "falta el valor siguiente");
  for (const p of params) {
    assert.ok(!/(db[-_/]|database|llm|assistant|admin[-_/]?(email|seed))/i.test(attr(p.body, "name") ?? "") || !/SecureString/.test(p.body) || /edge\/origin-verify/.test(p.body),
      `${p.name}: un secreto de §2.11 no debe ser recurso de la IaC (su valor entraría al estado)`);
  }
});

test("INV-16 / INV-15 · R8-R11 · sonda fuera de la VPC, solo latido apagada, alarmas con aviso", () => {
  const fn = one("aws_lambda_function")[0];
  assert.doesNotMatch(fn.body, /vpc_config\s*\{/, "la sonda debe estar fuera de la VPC");
  assert.ok(res("aws_cloudwatch_event_rule").length + res("aws_scheduler_schedule").length >= 1, "falta la programación de la sonda");
  assert.match(SRC, /probe_interval_minutes/, "la programación no usa probe_interval_minutes");
  assert.match(SRC, /probe_enabled/, "la sonda no respeta probe_enabled");
  assert.ok(res("aws_sns_topic").length >= 1, "falta el tema de avisos");
  const alarms = res("aws_cloudwatch_metric_alarm");
  const text = alarms.map((a) => a.body).join("\n");
  assert.match(text, /ApproximateAgeOfOldestMessage/, "falta la alarma de edad del mensaje más antiguo (R11)");
  assert.match(text, /alarm_queue_oldest_age_seconds/, "la alarma de edad no usa alarm_queue_oldest_age_seconds");
  assert.match(text, /ApproximateNumberOfMessagesVisible/, "falta la alarma de la DLQ");
  assert.match(text, /treat_missing_data\s*=\s*"breaching"/, "la alarma de silencio de la sonda debe tratar datos ausentes como falla");
  assert.ok(alarms.every((a) => /alarm_actions/.test(a.body)), "hay alarmas sin aviso al tema");
  assert.ok(res("aws_budgets_budget").length >= 1, "el presupuesto de 25 USD debe seguir declarado (R12)");
});
