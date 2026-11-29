// CP-43 · Ciclo de vida de la acción de escritura propuesta (DLT-047; SPEC-028 R12 a R17, R20, R21). Escenario protegido (`qa`).
// Intención: proponer no tiene efecto; solo confirma quien propuso; confirmar varias veces ejecuta una sola vez; vencida, descartada o
// fallida no ejecuta; al confirmar se revalidan franja y ámbito; queda una fila de auditoría por decisión sin texto de conversación.
// Presupuesto: ≤ 6 min. Entorno: ver SPEC-028_f5-assistant-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, scalar, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { bookableSite, slot, dayAhead, reserve } from "../booking/SPEC-025_f5-booking-support.spec.ts";
import {
  enabled, skipOf, startModel, boot, ask, proposals, confirm, reject, sql, num, brief, proposalCount, auditOf, reservations, closures,
  type Model,
} from "./SPEC-028_f5-assistant-support.spec.ts";

let core: Core | undefined, model: Model | undefined;
before(async () => { if (enabled("CP-43")) { model = await startModel(); core = await boot(model); } });
after(() => { core?.stop(); model?.close(); });
const opts = { skip: skipOf("CP-43"), timeout: 240_000 };

const hhmm = (hour: number) => `${String(hour).padStart(2, "0")}:00`; // el esquema de T-22 exige HH:MM
const book = (spaceId: string, hour: number) => ({
  tool: "propose_reservation",
  input: { space_id: spaceId, date: dayAhead(1), start_time: hhmm(hour), end_time: hhmm(hour + 1) },
});
async function propose(who: ReturnType<typeof actor>, spaceId: string, step: { tool: string; input: Record<string, unknown> }, text: string): Promise<any> {
  model!.plan(step);
  await ask(core!, who, spaceId, text);
  const mine = await proposals(core!, who, "pending");
  assert.equal(mine.length, 1, `una propuesta pendiente; resultados de herramienta: ${JSON.stringify(model!.toolResults()).slice(0, 300)}`);
  return mine[0];
}
const status = (id: string) => scalar(`SELECT status FROM ai_proposed_action WHERE action_id='${id}'`);

test("CP-43 · proponer no reserva; otra persona recibe 404; 20 confirmaciones a la vez dejan una sola reserva y una auditoría", opts, async () => {
  const { spaceId } = await bookableSite(core!);
  const u = actor("user"), other = actor("user"), admin = actor("admin", [], { mfa: true });
  const p = await propose(u, spaceId, book(spaceId, 17), "Resérvame la cancha mañana de 17 a 18 h, frase-marcadora-cp43");
  assert.equal(p.kind, "reservation_create");
  assert.equal(p.space.space_id, spaceId);
  assert.equal(reservations(spaceId), 0, "proponer no tiene efecto");
  const ttl = (Date.parse(p.expires_at) - Date.parse(p.created_at)) / 60_000;
  assert.ok(Math.abs(ttl - 10) <= 0.2, `vigencia de 10 minutos (observado ${ttl})`);
  for (const stranger of [other, admin]) {
    assert.equal((await confirm(core!, stranger, p.action_id)).status, 404, "propuesta ajena");
    assert.equal((await reject(core!, stranger, p.action_id)).status, 404);
  }
  assert.equal(reservations(spaceId), 0);
  const all = await Promise.all(Array.from({ length: 20 }, () => confirm(core!, u, p.action_id)));
  assert.deepEqual([...new Set(all.map((r) => r.status))], [200], all.map(brief).slice(0, 4).join(" | "));
  assert.equal(reservations(spaceId, "status='confirmed'"), 1, "una sola reserva");
  const id = scalar(`SELECT reservation_id FROM reservation WHERE space_id='${spaceId}'`);
  assert.deepEqual([...new Set(all.map((r) => r.body.action.result?.ref))], [id], "todas las respuestas citan la misma reserva");
  assert.equal(scalar(`SELECT app_user_id FROM reservation WHERE reservation_id='${id}'`), u.userId);
  assert.equal(status(p.action_id), "confirmed");
  assert.equal((await reject(core!, u, p.action_id)).status, 409, "una confirmada no se descarta");
  assert.equal(auditOf(p.action_id), 1, "una fila de auditoría por decisión");
  assert.equal(num(`SELECT count(*) FROM audit_log WHERE detail::text LIKE '%frase-marcadora-cp43%'`), 0, "sin texto de la conversación");
});

test("CP-43 · descartada, vencida o con el asistente apagado: confirmar responde 409 y no hay reserva", opts, async () => {
  const { spaceId } = await bookableSite(core!);
  const u = actor("user"), admin = actor("admin", [], { mfa: true });
  const a = await propose(u, spaceId, book(spaceId, 9), "Reserva mañana a las 9");
  assert.equal((await reject(core!, u, a.action_id)).status, 200);
  assert.equal((await reject(core!, u, a.action_id)).status, 200, "repetir el descarte");
  assert.equal((await confirm(core!, u, a.action_id)).status, 409);
  const b = await propose(u, spaceId, book(spaceId, 10), "Reserva mañana a las 10");
  sql(`UPDATE ai_proposed_action SET created_at=now()-interval '20 minutes', expires_at=now()-interval '1 second' WHERE action_id='${b.action_id}';`);
  assert.equal((await confirm(core!, u, b.action_id)).status, 409, "vencida");
  const c = await propose(u, spaceId, book(spaceId, 11), "Reserva mañana a las 11");
  const off = await api(core!, "PUT", "/api/v1/feature-switches/ai_assistant", admin, { enabled: false });
  try {
    assert.ok(off.status < 300, `interruptor: ${brief(off)}`);
    await new Promise((r) => setTimeout(r, 6_000));
    assert.equal((await confirm(core!, u, c.action_id)).status, 409, "interruptor apagado");
    assert.equal(status(c.action_id), "expired");
  } finally {
    await api(core!, "PUT", "/api/v1/feature-switches/ai_assistant", admin, { enabled: true });
  }
  assert.equal(reservations(spaceId), 0);
  assert.equal(auditOf(a.action_id), 1, "auditoría del descarte");
});

test("CP-43 · la franja se ocupa antes de confirmar: queda fallida con mensaje humano y sin segunda reserva", opts, async () => {
  const { spaceId } = await bookableSite(core!);
  const u = actor("user"), rival = actor("user");
  const p = await propose(u, spaceId, book(spaceId, 15), "Reserva mañana a las 15");
  assert.equal((await reserve(core!, rival, spaceId, slot(1, 15))).status, 201);
  const r = await confirm(core!, u, p.action_id);
  assert.ok([200, 409].includes(r.status), brief(r));
  assert.equal(status(p.action_id), "failed");
  assert.equal(scalar(`SELECT failure_code FROM ai_proposed_action WHERE action_id='${p.action_id}'`), "slot_taken");
  const view = await api(core!, "GET", `/api/v1/assistant/proposed-actions/${p.action_id}`, u);
  assert.match(String(view.body.failure_message), /La franja ya no está libre/);
  assert.equal((await confirm(core!, u, p.action_id)).status, 409);
  assert.equal(reservations(spaceId), 1, "solo la reserva del rival");
  model!.plan(book(spaceId, 15));
  await ask(core!, u, spaceId, "Inténtalo otra vez a las 15");
  assert.equal(proposalCount(u.userId), 1, "con la franja ocupada no se crea propuesta");
  assert.doesNotMatch(model!.toolResults().at(-1)?.text ?? "", /Exception|\bat [a-z]+\.[a-z]+\./, "causa legible, sin traza");
});

test("CP-43 · cierre propuesto por operador: sin efecto hasta confirmar; si pierde el espacio, 403 y fallida", opts, async () => {
  const { spaceId, op } = await bookableSite(core!);
  const mine = await bookableSite(core!);
  const close = (id: string) => {
    const s = slot(3, 8);
    return { tool: "propose_space_closure", input: { space_id: id, starts_at: s.starts_at, ends_at: slot(3, 11).ends_at, reason: "maintenance" } };
  };
  const p = await propose(op, spaceId, close(spaceId), "Cierra el espacio en tres días de 8 a 12 h");
  assert.equal(p.kind, "space_closure");
  assert.equal(p.summary.second_step, true, "cerrar pide un segundo paso");
  assert.equal(closures(spaceId), 0);
  sql(`DELETE FROM space_assignment WHERE app_user_id='${op.userId}';`);
  assert.equal((await confirm(core!, op, p.action_id)).status, 403);
  assert.equal(status(p.action_id), "failed");
  assert.equal(scalar(`SELECT failure_code FROM ai_proposed_action WHERE action_id='${p.action_id}'`), "out_of_scope");
  assert.equal(closures(spaceId), 0);

  const q = await propose(mine.op, mine.spaceId, close(mine.spaceId), "Cierra mi espacio en tres días");
  const ok = await confirm(core!, mine.op, q.action_id);
  assert.equal(ok.status, 200, brief(ok));
  assert.equal(closures(mine.spaceId), 1);
});

test("CP-43 · cancelar la reserva de un tercero exige motivo y el motivo llega al afectado", opts, async () => {
  const { spaceId, op } = await bookableSite(core!);
  const u = actor("user");
  const made = await reserve(core!, u, spaceId, slot(2, 16));
  assert.equal(made.status, 201, brief(made));
  const rid = made.body.reservation_id;
  const input = { space_id: spaceId, reservation_id: rid };
  model!.plan({ tool: "propose_reservation_cancellation", input });
  await ask(core!, op, spaceId, "Cancela la reserva de esa persona");
  assert.equal(proposalCount(op.userId), 0, "sin motivo no hay propuesta");
  const p = await propose(op, spaceId, { tool: "propose_reservation_cancellation", input: { ...input, reason: "Motivo-cp43 riego del césped" } }, "Cancélala por riego");
  assert.equal(reservations(spaceId, "status='confirmed'"), 1);
  const r = await confirm(core!, op, p.action_id);
  assert.equal(r.status, 200, brief(r));
  assert.equal(reservations(spaceId, "status='cancelled'"), 1);
  const deadline = Date.now() + 40_000;
  const told = () => num(`SELECT count(*) FROM notification WHERE recipient_id='${u.userId}' AND payload::text LIKE '%Motivo-cp43%'`);
  while (told() === 0 && Date.now() < deadline) await new Promise((res) => setTimeout(res, 2_000));
  assert.ok(told() >= 1, "el aviso de cancelación al afectado incluye el motivo");
});
