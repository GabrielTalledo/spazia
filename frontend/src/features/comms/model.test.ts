// Reglas puras de comunicaciones, favoritos, correo por tipo y baja pública (FE-28, FE-99, FE-202).
import { describe, expect, it } from "vitest";
import { move } from "../home/model";
import { emailKindRows } from "../notifications/model";
import { failureOf } from "../unsubscribe/api";
import { draftFrom, fromLocalInput, noticeState, toNotice, validRange } from "./model";

describe("avisos", () => {
  const ahora = Date.parse("2026-11-28T12:00:00Z");
  it("un publicado vencido deja de estar vigente", () => {
    expect(noticeState({ status: "published", expires_at: "2026-11-28T11:59:00Z" }, ahora)).toBe("expired");
    expect(noticeState({ status: "published", expires_at: "2026-11-28T12:01:00Z" }, ahora)).toBe("active");
    expect(noticeState({ status: "draft", expires_at: null }, ahora)).toBe("draft");
  });
  it("la hora escrita es de Lima y el rango de reservas no pasa de 31 días", () => {
    expect(Date.parse(fromLocalInput("2026-11-28T07:00"))).toBe(ahora);
    expect(validRange("2026-11-01T00:00", "2026-12-02T00:00")).toBe(true);
    expect(validRange("2026-11-01T00:00", "2026-12-02T00:01")).toBe(false);
    expect(validRange("2026-11-02T00:00", "2026-11-01T00:00")).toBe(false);
  });
});

describe("escritura de avisos", () => {
  const original = {
    kind: "info",
    title: "Aviso",
    body: "Texto",
    status: "published",
    audience: { kind: "space_users" },
    send_email: true,
  } as const;
  it("publicado o archivado, solo viaja lo editable", () => {
    for (const status of ["published", "archived"] as const)
      expect(Object.keys(toNotice(draftFrom(original), status, original)).sort()).toEqual([
        "body",
        "expires_at",
        "kind",
        "status",
        "title",
      ]);
  });
  it("en borrador viajan la audiencia y el correo", () => {
    const borrador = { ...original, status: "draft" } as const;
    expect(toNotice(draftFrom(borrador), "published", borrador)).toMatchObject({ send_email: true, audience: {} });
  });
});

describe("correo y favoritos", () => {
  it("todo activado por defecto; la alerta crítica no se apaga y el parte diario es del personal", () => {
    const filas = emailKindRows([{ kind: "alert_critical", enabled: false, configurable: false }], false);
    expect(filas.every((f) => f.enabled)).toBe(true);
    expect(filas.find((f) => f.kind === "alert_critical")?.configurable).toBe(false);
    expect(filas.some((f) => f.kind === "daily_ops")).toBe(false);
    expect(emailKindRows(undefined, true).some((f) => f.kind === "daily_ops")).toBe(true);
  });
  it("reordena sin salirse de la lista", () => {
    expect(move([1, 2, 3], 0, 1)).toEqual([2, 1, 3]);
    expect(move([1, 2, 3], 0, -1)).toEqual([1, 2, 3]);
  });
  it("cada respuesta de la baja tiene una salida distinta", () => {
    expect(failureOf(401, "token_expired")).toBe("expired");
    expect(failureOf(401, "invalid_signature")).toBe("invalid");
    expect(failureOf(403)).toBe("forbidden");
    expect(failureOf(429)).toBe("busy");
    expect(failureOf(503)).toBe("error");
  });
});
