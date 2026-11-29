// SPEC-025 · Apoyo común de los escenarios protegidos de eventos, series, espera y liberación (LOTE-F5-02). Lo mantiene `qa`.
// No contiene requisitos. Los escenarios son de caja negra: núcleo real + base de la Compose + emulador de SQS.
//
// Compuerta: ACCEPT_F5=FE-10,FE-07,FE-05,FE-06,CP-34 (o all). Sin ella, o sin entorno, cada prueba queda omitida con su motivo.
// Entorno (una sola corrida con contenedores a la vez en la máquina; candado C:/tmp/spazia-tc.lock):
//   docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml down -v && ... up -d --wait
//   SPAZIA_DB_HOST=127.0.0.1 SPAZIA_DB_PORT=55432 SPAZIA_DB_CONTAINER=tesis-spazia-local-db-1 SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD
//   (los de compose.env) JAVA_HOME=$HOME/tools/jdk-21 JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/tmp/jdkuds
//   ACCEPT_F5=all node --experimental-strip-types --test --test-concurrency=1 \
//     tools/acceptance/booking/FE-10_cupo-de-evento.spec.ts tools/acceptance/booking/FE-07_serie-con-conflicto.spec.ts \
//     tools/acceptance/booking/FE-05_oferta-que-vence.spec.ts tools/acceptance/booking/FE-06_liberacion-sin-penalidad.spec.ts \
//     tools/acceptance/booking/CP-34_recordatorios.spec.ts
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, actor, api, run, scalar, ALWAYS_OPEN, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaDate, limaMidnight } from "../backend/SPEC-002_f3-support.spec.ts";

const ENV = await f3Skip();
const GATE = (process.env.ACCEPT_F5 ?? "").split(",").map((s) => s.trim());
export const envSkip = ENV;
export const skipOf = (id: string): string | false =>
  !GATE.includes("all") && !GATE.includes(id) ? `compuerta cerrada: ACCEPT_F5 no incluye ${id}` : ENV;
export const enabled = (id: string): boolean => skipOf(id) === false;

const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const hhmm = (ms: number) => new Date(ms - 5 * HOUR).toISOString().slice(11, 16);

export async function boot(): Promise<Core> {
  const q = await createQueues();
  const far = Date.now() + 12 * HOUR; // ventana de silencio de un minuto, lejos de la hora de la corrida
  return startCore(q.url, {
    SPAZIA_ASSISTANT_PROVIDER: "none",
    SPAZIA_SCHEDULING_POLL_INTERVAL_MS: "2000",
    SPAZIA_NOTIFICATION_REMINDER_INTERVAL_MS: "3000",
    SPAZIA_NOTIFICATION_QUIETSTART: hhmm(far),
    SPAZIA_NOTIFICATION_QUIETEND: hhmm(far + 60_000),
    SPAZIA_NOTIFICATION_QUIET_START: hhmm(far),
    SPAZIA_NOTIFICATION_QUIET_END: hhmm(far + 60_000),
  });
}

export function sql(statement: string): void {
  const r = run(statement);
  assert.equal(r.status, 0, `SQL de preparación: ${r.err.split("\n").slice(0, 4).join(" ")}`);
}
export const num = (q: string): number => Number(scalar(q));
export const brief = (r: { status: number; body: unknown }) => `${r.status} ${JSON.stringify(r.body).slice(0, 240)}`;

export type Site = { spaceId: string; op: Actor };
export async function bookableSite(core: Core, policy: Record<string, unknown> = {}): Promise<Site> {
  const { spaceId } = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [spaceId]);
  const r = await api(core, "PUT", `/api/v1/spaces/${spaceId}/booking-policy`, op, {
    slot_minutes: 60, min_minutes: 60, max_minutes: 120, max_advance_days: 60, max_active_per_user: 20,
    cancel_deadline_minutes: 60, no_show_release_minutes: 15, waitlist_enabled: true, check_in_required: false,
    waitlist_offer_minutes: 30, ...policy,
  });
  assert.ok(r.status < 300, `política de reserva: ${brief(r)}`);
  return { spaceId, op };
}

/** Franja de una hora a las `hour`:00 de Lima dentro de `daysAhead` días. */
export function slot(daysAhead: number, hour = 10): { starts_at: string; ends_at: string } {
  const start = limaMidnight(-daysAhead) + hour * HOUR;
  return { starts_at: new Date(start).toISOString(), ends_at: new Date(start + HOUR).toISOString() };
}
export const dayAhead = (n: number) => limaDate(Date.now() + n * DAY);
export const addDays = (date: string, n: number) => new Date(Date.parse(`${date}T12:00:00Z`) + n * DAY).toISOString().slice(0, 10);
export const isoWeekday = (date: string) => ((new Date(`${date}T12:00:00Z`).getUTCDay() + 6) % 7) + 1;

export const reserve = (core: Core, who: Actor, spaceId: string, s: { starts_at: string; ends_at: string }) =>
  api(core, "POST", `/api/v1/spaces/${spaceId}/reservations`, who, { ...s, party_size: 1 });

export const weeklySeries = (core: Core, who: Actor, spaceId: string, first: string, weeks: number) =>
  api(core, "POST", `/api/v1/spaces/${spaceId}/reservation-series`, who, {
    by_weekday: [isoWeekday(first)], interval_weeks: 1, start_time: "10:00", duration_minutes: 60,
    first_date: first, until_date: addDays(first, 7 * (weeks - 1)), party_size: 1,
  });

export async function myWaitlist(core: Core, who: Actor, entryId: string): Promise<any> {
  const r = await api(core, "GET", "/api/v1/me/waitlist", who);
  assert.equal(r.status, 200, `mis esperas: ${brief(r)}`);
  return r.body.items.find((e: any) => e.waitlist_entry_id === entryId) ?? null;
}
export async function notices(core: Core, who: Actor, kind: string): Promise<any[]> {
  const r = await api(core, "GET", "/api/v1/me/notifications", who);
  assert.equal(r.status, 200, `mis avisos: ${brief(r)}`);
  return r.body.items.filter((n: any) => n.source_kind === kind);
}

/** Adelanta la próxima ejecución de una tarea programada global. */
export function forceTask(kind: "waitlist_offers" | "no_show_release"): void {
  assert.ok(num(`SELECT count(*) FROM scheduled_task WHERE kind='${kind}'`) >= 1, `no existe la tarea programada ${kind}`);
  sql(`UPDATE scheduled_task SET next_run_at = clock_timestamp() - interval '1 second' WHERE kind='${kind}';`);
}

/** Mueve una reserva (y su franja de calendario) para que haya empezado hace `minutes` minutos. */
export function startedAgo(reservationId: string, minutes: number): void {
  const from = `date_trunc('minute', now()) - interval '${minutes} minutes'`;
  sql(`
UPDATE calendar_slot SET slot = tstzrange(${from}, ${from} + interval '60 minutes')
 WHERE calendar_slot_id = (SELECT calendar_slot_id FROM reservation WHERE reservation_id='${reservationId}');
UPDATE reservation SET starts_at = ${from}, ends_at = ${from} + interval '60 minutes',
       created_at = LEAST(created_at, ${from} - interval '1 day') WHERE reservation_id='${reservationId}';`);
  // La reserva se creó antes de su inicio, como en el flujo real (sin esto quedaría «creada ya empezada», DPR-084).
}

export const overlaps = (spaceId: string): number => num(`
SELECT count(*) FROM calendar_slot a JOIN calendar_slot b
  ON a.space_id=b.space_id AND a.calendar_slot_id < b.calendar_slot_id AND a.slot && b.slot
 WHERE a.space_id='${spaceId}' AND a.status='active' AND b.status='active'`);
