// FE-114 (borrador nunca enviado) y FE-75 (acción solo tras confirmar) · SPEC-028 R9 a R11, R15, INV-09. Escenario protegido (`qa`).
// Presupuesto: ≤ 3 min. Entorno: ver ../assistant-actions/SPEC-028_f5-assistant-support.spec.ts.
// Dependencias de otras líneas: el borrador lo implementa `notification` (03) y la tarea `operations` (06).
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, scalar, ALWAYS_OPEN, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import {
  enabled, skipOf, startModel, boot, ask, proposals, confirm, num, brief, proposalCount, type Model,
} from "../assistant-actions/SPEC-028_f5-assistant-support.spec.ts";

let core: Core | undefined, model: Model | undefined;
before(async () => { if (enabled("FE-114") || enabled("FE-75")) { model = await startModel(); core = await boot(model); } });
after(() => { core?.stop(); model?.close(); });

const site = () => seedSite({ status: "active", openingHours: ALWAYS_OPEN }).spaceId;
const notices = (space: string, where = "true") => num(`SELECT count(*) FROM notice WHERE space_id='${space}' AND ${where}`);
const sent = (space: string) => num(`SELECT count(*) FROM notification WHERE space_id='${space}'`);
const DRAFT = { kind: "closure", fact: { summary: "Cierre por calor mañana de 12 a 15 h" }, audience: "space_users" };

test("FE-114 · desde el formulario y desde el chat solo nace un borrador: nada publicado ni encolado", { skip: skipOf("FE-114"), timeout: 180_000 }, async () => {
  const space = site(), op = actor("operator", [space]);
  const r = await api(core!, "POST", `/api/v1/spaces/${space}/assistant/drafts`, op, DRAFT);
  assert.equal(r.status, 201, brief(r));
  assert.deepEqual([r.body.status, r.body.sent], ["draft", false]);
  assert.ok(r.body.title && r.body.body, "devuelve el texto para editar");
  assert.equal((await api(core!, "POST", `/api/v1/spaces/${space}/assistant/drafts`, actor("user"), DRAFT)).status, 403);
  assert.equal((await api(core!, "POST", `/api/v1/spaces/${space}/assistant/drafts`, actor("operator", [site()]), DRAFT)).status, 403);
  assert.equal(notices(space), 1);

  model!.plan({ tool: "draft_announcement", input: { space_id: space, kind: "closure", topic: DRAFT.fact.summary } });
  await ask(core!, op, space, "Redacta un aviso de cierre por calor para mañana de 12 a 15 h");
  assert.equal(notices(space), 2, `resultado de herramienta: ${JSON.stringify(model!.toolResults()).slice(0, 300)}`);
  assert.equal(notices(space, "status='draft' AND origin='assistant'"), 2);
  await new Promise((res) => setTimeout(res, 5_000));
  assert.equal(sent(space), 0, "nunca se encola");
});

test("FE-114 · con la IA apagada el borrador sale de la plantilla, sin llamar al modelo", { skip: skipOf("FE-114"), timeout: 120_000 }, async () => {
  const space = site(), op = actor("operator", [space]), admin = actor("admin", [], { mfa: true });
  const off = await api(core!, "PUT", "/api/v1/feature-switches/ai", admin, { enabled: false });
  try {
    assert.ok(off.status < 300, `interruptor: ${brief(off)}`);
    await new Promise((res) => setTimeout(res, 6_000));
    const calls = num("SELECT count(*) FROM ai_call");
    const r = await api(core!, "POST", `/api/v1/spaces/${space}/assistant/drafts`, op, DRAFT);
    assert.equal(r.status, 201, brief(r));
    assert.deepEqual([r.body.status, r.body.assisted, r.body.sent], ["draft", false, false]);
    assert.equal(num("SELECT count(*) FROM ai_call"), calls);
  } finally {
    await api(core!, "PUT", "/api/v1/feature-switches/ai", admin, { enabled: true });
  }
});

test("FE-75 · tarea propuesta: cero filas hasta confirmar; confirmar crea una sola en el espacio", { skip: skipOf("FE-75"), timeout: 120_000 }, async () => {
  const space = site(), op = actor("operator", [space]);
  const tasks = () => num(`SELECT count(*) FROM work_item WHERE space_id='${space}'`);
  model!.plan({ tool: "propose_action", input: { space_id: space, action: "create_work_item", params: { title: "Revisar la red", description: "Está floja en un extremo", priority: "medium", due_on: null, alert_id: null } } });
  await ask(core!, op, space, "Crea una tarea para revisar la red");
  const [p] = await proposals(core!, op, "pending");
  assert.ok(p, `sin propuesta: ${JSON.stringify(model!.toolResults()).slice(0, 300)}`);
  assert.equal(p.kind, "work_item");
  assert.equal(tasks(), 0, "proponer no crea la tarea");
  const a = await confirm(core!, op, p.action_id);
  const b = await confirm(core!, op, p.action_id);
  assert.equal(a.status, 200, brief(a));
  assert.equal(b.status, 200, brief(b));
  assert.equal(b.body.action.result.ref, a.body.action.result.ref);
  assert.equal(tasks(), 1);
  assert.equal(scalar(`SELECT created_by FROM work_item WHERE space_id='${space}'`), op.userId, "con la identidad de quien confirma");
});

test("FE-75 · create_closure por propose_action se rechaza; fuera del ámbito no hay propuesta", { skip: skipOf("FE-75"), timeout: 120_000 }, async () => {
  const space = site(), other = site(), op = actor("operator", [space]);
  for (const input of [
    { space_id: space, action: "create_closure", params: {} },
    { space_id: other, action: "create_work_item", params: { title: "Ajena", description: "x", priority: "low", due_on: null, alert_id: null } },
  ]) {
    model!.plan({ tool: "propose_action", input });
    await ask(core!, op, space, `Haz la acción en ${input.space_id.slice(0, 4)} (${input.action})`);
    assert.equal(model!.toolResults().at(-1)?.isError, true, "error de herramienta");
  }
  assert.equal(proposalCount(op.userId), 0);
  assert.equal(num(`SELECT count(*) FROM closure WHERE space_id='${space}'`) + num(`SELECT count(*) FROM work_item WHERE space_id='${other}'`), 0);
});
