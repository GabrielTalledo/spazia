// Lógica de las notificaciones: origen por rol, agrupación por día, lectura, consentimiento, silencio y presupuesto.
import { describe, expect, it } from "vitest";
import type { EmailBudget, Notification, NotificationSettings, RecipientRule } from "./api";
import {
  budgetView,
  effectiveChannel,
  emailConsent,
  groupByDay,
  newRule,
  originOf,
  quietOf,
  sortRules,
  unreadCount,
  validateRule,
  withRead,
} from "./model";

const ESPACIO = "00000000-0000-4000-8000-0000000000a1";
const nota = (over: Partial<Notification> = {}): Notification => ({
  notification_id: "n1",
  source_kind: "alert",
  source_id: "a1",
  title: "Calor alto",
  space_id: ESPACIO,
  created_at: "2026-11-26T15:00:00Z",
  read_at: null,
  ...over,
});
const slug = (id: string) => (id === ESPACIO ? "cancha-norte" : undefined);

describe("originOf", () => {
  it("lleva al operador a la alerta del espacio", () => {
    expect(originOf(nota(), "operator", slug)?.path).toBe("/ops/alerts?space=cancha-norte&alert=a1");
  });
  it("a la persona usuaria la lleva al panel, no a una vista que no puede abrir", () => {
    expect(originOf(nota(), "user", slug)?.path).toBe("/panel?space=cancha-norte");
  });
  it("una reserva abre mis reservas y un boletín no tiene origen", () => {
    expect(originOf(nota({ source_kind: "reservation" }), "user", slug)?.path).toBe(
      "/bookings?space=cancha-norte&tab=mine",
    );
    expect(originOf(nota({ source_kind: "bulletin" }), "user", slug)).toBeNull();
  });
});

describe("bandeja", () => {
  const ahora = Date.parse("2026-11-26T18:00:00Z");
  it("agrupa por día del más reciente al más antiguo", () => {
    const g = groupByDay(
      [
        nota({ notification_id: "a", created_at: "2026-11-24T15:00:00Z" }),
        nota({ notification_id: "b", created_at: "2026-11-26T16:00:00Z" }),
        nota({ notification_id: "c", created_at: "2026-11-25T15:00:00Z" }),
      ],
      ahora,
    );
    expect(g.map((x) => x.label.key)).toEqual(["notif.day.today", "notif.day.yesterday", "notif.day.other"]);
  });
  it("la lectura masiva no marca lo que llegó después del instante pedido", () => {
    const items = [nota({ notification_id: "a" }), nota({ notification_id: "b", created_at: "2026-11-26T17:30:00Z" })];
    const r = withRead(items, "2026-11-26T17:00:00Z");
    expect(unreadCount(r)).toBe(1);
    expect(r[1].read_at).toBeNull();
  });
  it("la lectura individual solo marca la elegida", () => {
    const r = withRead(
      [nota({ notification_id: "a" }), nota({ notification_id: "b" })],
      "2026-11-26T17:00:00Z",
      new Set(["b"]),
    );
    expect(r.map((n) => Boolean(n.read_at))).toEqual([false, true]);
  });
});

describe("consentimiento", () => {
  const s = (pref: "platform" | "email", granted?: boolean): NotificationSettings => ({
    preferred_channel: pref,
    consents:
      granted === undefined
        ? []
        : [
            { channel: "email", granted: !granted, decided_at: "2026-11-01T00:00:00Z", notice_version: "v" },
            { channel: "email", granted, decided_at: "2026-11-20T00:00:00Z", notice_version: "v" },
          ],
  });
  it("rige la decisión más reciente", () => {
    expect(emailConsent(s("email", true))?.granted).toBe(true);
  });
  it("sin permiso vigente el correo cae a la plataforma", () => {
    expect(effectiveChannel(s("email", false))).toBe("platform");
    expect(effectiveChannel(s("email"))).toBe("platform");
    expect(effectiveChannel(s("email", true))).toBe("email");
  });
});

describe("reglas de destinatarios", () => {
  it("por defecto silencian de 22:00 a 07:00 y la alta nunca se silencia", () => {
    expect(quietOf(newRule()).params).toEqual({ start: "22:00", end: "07:00" });
    expect(quietOf({ ...newRule(), min_severity: "high" }).key).toBe("notif.quiet.never");
  });
  it("valida horas iguales y persona faltante", () => {
    const r: RecipientRule = { ...newRule(), quiet_start: "07:00", quiet_end: "07:00" };
    expect(validateRule(r, true)).toEqual({
      quiet: { key: "notif.rules.err.quietSame" },
      person: { key: "notif.rules.err.person" },
    });
    expect(validateRule(newRule(), false)).toEqual({});
  });
  it("ordena aviso inicial antes que escalamiento y la severidad alta primero", () => {
    const o = sortRules([
      newRule("escalation"),
      { ...newRule(), min_severity: "low" },
      { ...newRule(), min_severity: "high" },
    ]);
    expect(o.map((r) => `${r.stage}-${r.min_severity}`)).toEqual(["initial-high", "initial-low", "escalation-high"]);
  });
});

describe("presupuesto de correo", () => {
  const b = (used: number): EmailBudget => ({ day: "2026-11-26", daily_limit: 80, used, pending_budget_count: 0 });
  it("avisa desde el 80 % y se agota en el tope", () => {
    expect(budgetView(b(10)).tone).toBe("ok");
    expect(budgetView(b(70)).tone).toBe("warn");
    expect(budgetView(b(80))).toMatchObject({ tone: "critical", left: 0, pct: 100 });
  });
});
