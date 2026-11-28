// CP-01 · Contratos de F4: operaciones nuevas del núcleo (spazia-api 1.11.0) y esquemas nuevos (SPEC-019..024).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: cada operación que F4 añade existe con su método, ruta y roles; las operaciones con efecto fijan sus errores;
// crear versiones de zonas es solo del administrador; y los cinco esquemas nuevos aceptan sus ejemplos válidos y rechazan los inválidos.
// Ejecución: node --experimental-strip-types --test tools/acceptance/contracts/CP-01_f4-esquemas-y-operaciones.spec.ts
// Requiere Python con jsonschema, referencing y PyYAML; PYTHON elige el intérprete.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const CONTRACTS = join(ROOT, "contracts");
const PY = process.env.PYTHON ?? "python";

const OPENAPI_DUMP = `
import json, sys, yaml
d = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))
out = {}
for p, v in d["paths"].items():
    for m, o in v.items():
        if m in ("get", "post", "put", "patch", "delete"):
            out[o["operationId"]] = {"method": m.upper(), "path": p, "roles": o.get("x-roles"), "responses": sorted(o["responses"])}
print(json.dumps({"version": d["info"]["version"], "ops": out}))
`;
const SCHEMA_CHECK = `
import json, pathlib, sys
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
root = pathlib.Path(sys.argv[1])
schemas = [json.loads(p.read_text(encoding="utf-8")) for p in (root / "schemas").glob("*.schema.json")]
registry = Registry().with_resources((s["$id"], Resource.from_contents(s)) for s in schemas)
by_id = {s["$id"]: s for s in schemas}
out = []
for case in json.load(sys.stdin):
    out.append(len(list(Draft202012Validator(by_id[case["schema"]], registry=registry).iter_errors(case["doc"]))))
print(json.dumps(out))
`;

const py = (code: string, args: string[], input?: unknown) => {
  const r = spawnSync(PY, ["-X", "utf8", "-c", code, ...args], { input: input === undefined ? undefined : JSON.stringify(input), encoding: "utf-8" });
  assert.equal(r.status, 0, `Python falló: ${r.stderr}`);
  return JSON.parse(r.stdout);
};

type Op = { method: string; path: string; roles: string[] | null; responses: string[] };
const api = py(OPENAPI_DUMP, [join(CONTRACTS, "openapi", "spazia-api.openapi.yaml")]) as { version: string; ops: Record<string, Op> };
const A = ["admin"], OA = ["operator", "admin"], ALL = ["user", "operator", "admin"];
const P = "/api/v1";
// operationId -> [método, ruta, roles, con efecto]
const EXPECTED: Record<string, [string, string, string[], boolean]> = {
  deleteConversation: ["DELETE", `${P}/assistant/conversations/{conversation_id}`, ALL, true],
  getAssistantQuota: ["GET", `${P}/assistant/quota`, ALL, false],
  listGuidedQueries: ["GET", `${P}/assistant/guided-queries`, ALL, false],
  runGuidedQuery: ["POST", `${P}/assistant/guided-queries/{guided_query_key}`, ALL, true],
  listFeatureSwitches: ["GET", `${P}/feature-switches`, A, false],
  setFeatureSwitch: ["PUT", `${P}/feature-switches/{switch_key}`, A, true],
  getSpaceAiBudget: ["GET", `${P}/spaces/{space_id}/ai-budget`, A, false],
  setSpaceAiBudget: ["PUT", `${P}/spaces/{space_id}/ai-budget`, A, true],
  getAiUsage: ["GET", `${P}/assistant/usage`, A, false],
  getReportSummary: ["GET", `${P}/spaces/{space_id}/reports/{report_id}/summary`, OA, false],
  generateReportSummary: ["POST", `${P}/spaces/{space_id}/reports/{report_id}/summary`, OA, true],
  publishReportSummary: ["POST", `${P}/spaces/{space_id}/reports/{report_id}/summary/publish`, OA, true],
  getMyFavoriteSpaces: ["GET", `${P}/me/favorite-spaces`, ALL, false],
  setMyFavoriteSpaces: ["PUT", `${P}/me/favorite-spaces`, ALL, true],
  listMyNotices: ["GET", `${P}/me/notices`, ALL, false],
  previewNoticeAudience: ["POST", `${P}/spaces/{space_id}/notice-audience-preview`, OA, true],
  describeEmailUnsubscribe: ["GET", `${P}/email-unsubscribe`, ["user"], false],
  unsubscribeEmail: ["POST", `${P}/email-unsubscribe`, ["user"], true],
  getApiClientUsage: ["GET", `${P}/api-clients/{api_client_id}/usage`, A, false],
  deleteWebhook: ["DELETE", `${P}/spaces/{space_id}/webhooks/{webhook_id}`, A, true],
  rotateWebhookSecret: ["POST", `${P}/spaces/{space_id}/webhooks/{webhook_id}/rotate-secret`, A, true],
  testWebhook: ["POST", `${P}/spaces/{space_id}/webhooks/{webhook_id}/test`, A, true],
  redeliverWebhookDelivery: ["POST", `${P}/spaces/{space_id}/webhooks/{webhook_id}/deliveries/{webhook_delivery_id}/redeliver`, A, true],
  getModelVersion: ["GET", `${P}/model-versions/{model_version_id}`, OA, false],
  getModelManifest: ["GET", `${P}/model-versions/{model_version_id}/manifest`, A, false],
  verifyModelArtifact: ["POST", `${P}/model-versions/{model_version_id}/artifact/verify`, A, true],
  setModelSignature: ["PUT", `${P}/model-versions/{model_version_id}/signature`, A, true],
  setModelMetrics: ["PUT", `${P}/model-versions/{model_version_id}/metrics`, A, true],
  approveModelVersion: ["POST", `${P}/model-versions/{model_version_id}/approve`, A, true],
  retireModelVersion: ["POST", `${P}/model-versions/{model_version_id}/retire`, A, true],
  getModelRollout: ["GET", `${P}/model-rollouts/{rollout_id}`, OA, false],
  abortModelRollout: ["POST", `${P}/model-rollouts/{rollout_id}/abort`, A, true],
  abortSpaceModelRollout: ["POST", `${P}/spaces/{space_id}/model-rollouts/{rollout_id}/abort`, OA, true],
  listAgentReleases: ["GET", `${P}/agent-releases`, A, false],
  registerAgentRelease: ["POST", `${P}/agent-releases`, A, true],
  approveAgentRelease: ["POST", `${P}/agent-releases/{agent_release_id}/approve`, A, true],
  listZoneVersions: ["GET", `${P}/spaces/{space_id}/zones/versions`, OA, false],
  getSnapshotQuota: ["GET", `${P}/spaces/{space_id}/snapshots/quota`, OA, false],
  listValidationCampaigns: ["GET", `${P}/spaces/{space_id}/validation-campaigns`, OA, false],
  createValidationCampaign: ["POST", `${P}/spaces/{space_id}/validation-campaigns`, A, true],
  getValidationCampaign: ["GET", `${P}/spaces/{space_id}/validation-campaigns/{campaign_id}`, OA, false],
  cancelValidationCampaign: ["POST", `${P}/spaces/{space_id}/validation-campaigns/{campaign_id}/cancel`, A, true],
  setManualCount: ["PUT", `${P}/spaces/{space_id}/validation-campaigns/{campaign_id}/sessions/{session_id}/manual-count`, A, true],
  getCountQuality: ["GET", `${P}/spaces/{space_id}/count-quality`, OA, false],
};

test("CP-01 · F4 · el contrato del núcleo es 1.11.0 o posterior", () => {
  const [maj, min] = api.version.split(".").map(Number);
  assert.ok(maj > 1 || (maj === 1 && min >= 11), `versión ${api.version}`);
});

for (const [id, [method, path, roles, effect]] of Object.entries(EXPECTED)) {
  test(`CP-01 · F4 · ${id}: ${method} ${path} con roles ${roles.join("/")}`, () => {
    const op = api.ops[id];
    assert.ok(op, `falta la operación ${id}`);
    assert.equal(op.method, method);
    assert.equal(op.path, path);
    assert.deepEqual([...(op.roles ?? [])].sort(), [...roles].sort(), "x-roles");
    if (effect) assert.ok(op.responses.some((c) => /^4\d\d$/.test(c)), "una operación con efecto documenta al menos un error 4xx");
  });
}

test("CP-01 · F4 · SPEC-024 · crear una versión de zonas es solo del administrador", () => {
  assert.deepEqual(api.ops.createZoneVersion?.roles, ["admin"]);
});

test("CP-01 · F4 · los identificadores de operación no se repiten", () => {
  const text = readFileSync(join(CONTRACTS, "openapi", "spazia-api.openapi.yaml"), "utf-8");
  const ids = [...text.matchAll(/^\s+operationId:\s*(\S+)/gm)].map((m) => m[1]);
  assert.equal(new Set(ids).size, ids.length);
});

const NEW_SCHEMAS: Record<string, string> = {
  "chart-spec": "urn:spazia:schema:chart-spec:1",
  "model-manifest": "urn:spazia:schema:model-manifest:1",
  "webhook-event": "urn:spazia:schema:webhook-event:1",
  "vision-config": "urn:spazia:schema:vision-config:1",
  "validation-result": "urn:spazia:schema:validation-result:1",
};
for (const [dir, id] of Object.entries(NEW_SCHEMAS)) {
  test(`CP-01 · F4 · esquema ${dir}: acepta sus ejemplos válidos y rechaza los inválidos`, () => {
    const load = (kind: string) => {
      const d = join(CONTRACTS, "examples", dir, kind);
      return readdirSync(d).filter((f) => f.endsWith(".json")).map((f) => ({ f, doc: JSON.parse(readFileSync(join(d, f), "utf-8")) }));
    };
    const valid = load("valid"), invalid = load("invalid");
    assert.ok(valid.length > 0 && invalid.length > 0, "debe haber ejemplos de ambos tipos");
    const res = py(SCHEMA_CHECK, [CONTRACTS], [...valid, ...invalid].map((x) => ({ schema: id, doc: x.doc }))) as number[];
    valid.forEach((x, i) => assert.equal(res[i], 0, `válido rechazado: ${x.f}`));
    invalid.forEach((x, i) => assert.ok(res[valid.length + i] > 0, `inválido aceptado: ${x.f}`));
  });
}
