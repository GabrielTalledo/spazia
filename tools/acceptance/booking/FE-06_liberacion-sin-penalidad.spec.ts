// FE-06 · Liberación por ausencia sin penalidad (SPEC-025 R14 a R16; INV-03, RS-08). Escenario protegido: lo mantiene `qa`.
// Intención: pasado el margen sin registro de llegada la reserva queda liberada con motivo y su franja deja de ocupar; no
// consume cuotas ni crea sanciones; el aviso no culpa; sin medición ni exigencia de registro no se libera; con registro, tampoco.
// Presupuesto: ≤ 4 min. Entorno y orden de ejecución: ver SPEC-025_f5-booking-support.spec.ts.
// No se afirma nada sobre la oferta a la espera tras la liberación (ver análisis del contrato del lote).
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, scalar, sleep, waitFor, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, bookableSite, slot, reserve, notices, forceTask, startedAgo, sql, num, brief } from "./SPEC-025_f5-booking-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-06")) core = await boot(); });
after(() => core?.stop());

const state = (id: string) => scalar(`SELECT status FROM reservation WHERE reservation_id='${id}'`);

test("FE-06 · sin registro de llegada la reserva se libera, sin sanción ni efecto en las cuotas", { skip: skipOf("FE-06"), timeout: 240_000 }, async () => {
  const strict = await bookableSite(core!, { check_in_required: true, max_active_per_user: 1, max_per_day_per_user: 1 });
  const arrived = await bookableSite(core!, { check_in_required: true });
  const unmeasured = await bookableSite(core!, { check_in_required: false });
  const absent = actor("user"), present = actor("user"), unknown = actor("user");
  const book = async (who: typeof absent, spaceId: string) => {
    const r = await reserve(core!, who, spaceId, slot(2));
    assert.equal(r.status, 201, brief(r));
    return r.body.reservation_id as string;
  };
  const gone = await book(absent, strict.spaceId);
  const here = await book(present, arrived.spaceId);
  const blind = await book(unknown, unmeasured.spaceId);
  sql(`UPDATE reservation SET checked_in_at = now() - interval '18 minutes' WHERE reservation_id='${here}';`);
  for (const id of [gone, here, blind]) startedAgo(id, 20);

  forceTask("no_show_release");
  await waitFor("la liberación", () => state(gone), (s) => s === "released", 90_000);
  assert.equal(scalar(`SELECT release_reason FROM reservation WHERE reservation_id='${gone}'`), "no_show");
  assert.equal(num(`SELECT count(*) FROM reservation WHERE reservation_id='${gone}' AND released_at IS NOT NULL`), 1);
  assert.equal(scalar(`SELECT cs.status FROM calendar_slot cs JOIN reservation r USING (calendar_slot_id) WHERE r.reservation_id='${gone}'`), "released");

  const notice = await waitFor("el aviso al titular", () => notices(core!, absent, "reservation_released"), (n) => n.length >= 1, 60_000);
  const text = `${notice[0].title} ${notice[0].body ?? ""}`;
  assert.doesNotMatch(text, /penaliz|penalidad|sanci[oó]n|incumpl|infracci|multa|castig/i, text);
  assert.equal(num(`SELECT count(*) FROM information_schema.tables WHERE table_name ~* '(sanction|penalt|strike)'`), 0);

  const hour = new Date(Math.ceil((Date.now() + 60_000) / 3_600_000) * 3_600_000);
  const soon = await reserve(core!, absent, strict.spaceId,
    { starts_at: new Date(hour.getTime() + 3_600_000).toISOString(), ends_at: new Date(hour.getTime() + 7_200_000).toISOString() });
  assert.equal(soon.status, 201, `la liberada no cuenta para las cuotas: ${brief(soon)}`);

  forceTask("no_show_release");
  await sleep(8_000);
  assert.equal(state(here), "confirmed", "con registro de llegada no se libera");
  assert.equal(state(blind), "confirmed", "sin medición y sin exigir registro no se infiere ausencia");
  assert.equal((await notices(core!, absent, "reservation_released")).length, 1, "un solo aviso");
});
