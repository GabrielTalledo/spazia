// Reglas puras de «API y webhooks»: límites del formulario de claves (R1, R2), filtro de destinos (R14), errores del
// servidor en su campo, último resultado de una entrega, reenvío (R18) y serie de uso por hora (R9).
import { describe, expect, it } from "vitest";
import { ProblemError } from "../identity/http";
import type { WebhookDelivery } from "./api";
import {
  canResend,
  clientBody,
  clientServerError,
  eventKey,
  hookServerError,
  hourlySeries,
  isAllowedUrl,
  lastDuration,
  lastResult,
  sortClients,
  validateClient,
  validateHook,
} from "./model";

const base = { name: "Campus virtual", spaces: ["s1"], scopes: ["space:read" as const], quota: "60" };

describe("validateClient", () => {
  it("acepta un borrador completo y arma el cuerpo con los espacios del alcance", () => {
    expect(validateClient(base)).toEqual({});
    expect(clientBody({ ...base, name: "  Campus virtual " })).toEqual({
      name: "Campus virtual",
      space_ids: ["s1"],
      scopes: ["space:read"],
      quota_per_minute: 60,
    });
  });
  it("exige al menos un espacio, un permiso y nombre de 1 a 80", () => {
    expect(validateClient({ ...base, spaces: [] }).spaces).toBe("apiadm.new.spacesError");
    expect(validateClient({ ...base, scopes: [] }).scopes).toBe("apiadm.new.scopesError");
    expect(validateClient({ ...base, name: "  " }).name).toBe("apiadm.new.nameError");
    expect(validateClient({ ...base, name: "x".repeat(81) }).name).toBe("apiadm.new.nameError");
  });
  it("limita la cuota a enteros entre 1 y 600", () => {
    for (const q of ["0", "601", "1.5", "-3", "", "abc"])
      expect(validateClient({ ...base, quota: q }).quota).toBe("apiadm.new.quotaError");
    for (const q of ["1", "600"]) expect(validateClient({ ...base, quota: q }).quota).toBeUndefined();
  });
});

describe("destinos de webhook", () => {
  it("solo admite https en el puerto 443", () => {
    expect(isAllowedUrl("https://campus.example.edu/avisos")).toBe(true);
    expect(isAllowedUrl("https://campus.example.edu:443/avisos")).toBe(true);
    expect(isAllowedUrl("http://campus.example.edu/avisos")).toBe(false);
    expect(isAllowedUrl("https://x.test:8443/")).toBe(false);
    expect(isAllowedUrl("https://usuario@campus.example.edu/")).toBe(false);
    expect(isAllowedUrl(`https://a.example/${"x".repeat(2048)}`)).toBe(false);
    expect(isAllowedUrl("no es una dirección")).toBe(false);
  });
  it("exige al menos un evento y descripción de hasta 200", () => {
    const d = { url: "https://a.example/", description: "", events: ["alert.opened" as const] };
    expect(validateHook(d)).toEqual({});
    expect(validateHook({ ...d, events: [] }).events).toBe("apiadm.form.eventsError");
    expect(validateHook({ ...d, description: "x".repeat(201) }).description).toBe("apiadm.form.descriptionError");
  });
  it("lleva el rechazo del servidor al campo del destino", () => {
    const bloqueado = new ProblemError(400, {
      status: 400,
      errors: [{ field: "url", message: "x", code: "destination_not_allowed" }],
    });
    expect(hookServerError(bloqueado)).toEqual({ url: "apiadm.form.urlBlocked" });
    expect(hookServerError(new ProblemError(409, { status: 409 }))).toEqual({ url: "apiadm.form.urlDuplicate" });
    expect(hookServerError(new ProblemError(500, { status: 500 }))).toBeNull();
  });
  it("lleva el nombre repetido y el espacio no válido a su lugar", () => {
    expect(clientServerError(new ProblemError(409, { status: 409 }))).toEqual({ name: "apiadm.new.duplicate" });
    expect(
      clientServerError(new ProblemError(400, { status: 400, errors: [{ field: "space_ids", message: "x" }] })),
    ).toBe("apiadm.new.badSpace");
  });
});

const entrega = (p: Partial<WebhookDelivery>): WebhookDelivery => ({
  webhook_delivery_id: "d1",
  event_type: "alert.opened",
  state: "delivered",
  attempts: 1,
  ...p,
});

describe("entregas", () => {
  it("muestra la duración del último intento y nada si no hubo intentos", () => {
    expect(lastDuration(entrega({ last_duration_ms: 0 }))).toBe(0);
    expect(lastDuration(entrega({ last_duration_ms: 240 }))).toBe(240);
    expect(lastDuration(entrega({ last_duration_ms: null }))).toBeNull();
  });
  it("describe el último resultado sin mostrar valores internos", () => {
    expect(lastResult(entrega({ last_status: 200 }))).toEqual({ key: "apiadm.dl.status", code: 200 });
    expect(lastResult(entrega({ state: "retrying", last_error: "http_status", last_status: 500 }))).toEqual({
      key: "apiadm.fail.status",
      code: 500,
    });
    expect(lastResult(entrega({ state: "dead", last_error: "blocked_destination" }))).toEqual({
      key: "apiadm.fail.blocked",
    });
    expect(lastResult(entrega({ state: "pending", attempts: 0 }))).toBeNull();
  });
  it("solo reenvía las entregas terminadas", () => {
    expect(canResend(entrega({ state: "delivered" }))).toBe(true);
    expect(canResend(entrega({ state: "dead" }))).toBe(true);
    expect(canResend(entrega({ state: "pending" }))).toBe(false);
    expect(canResend(entrega({ state: "retrying" }))).toBe(false);
  });
  it("traduce tipos de evento conocidos y agrupa los demás", () => {
    expect(eventKey("task_run.finished")).toBe("apiadm.event.taskFinished");
    expect(eventKey("work_item.status_changed")).toBe("apiadm.event.other");
  });
});

describe("hourlySeries", () => {
  it("da 24 horas que terminan en la hora actual y completa con cero las horas sin fila", () => {
    const ahora = new Date("2026-11-28T15:40:00Z");
    const serie = hourlySeries(
      [
        { hour: "2026-11-28T15:00:00Z", requests: 7, throttled: 1 },
        { hour: "2026-11-28T10:00:00Z", requests: 3, throttled: 0 },
        { hour: "2026-11-26T10:00:00Z", requests: 99, throttled: 0 },
      ],
      ahora,
    );
    expect(serie).toHaveLength(24);
    expect(serie[23]).toEqual({ hour: new Date("2026-11-28T15:00:00Z"), requests: 7, throttled: 1 });
    expect(serie[18].requests).toBe(3);
    expect(serie[0].hour).toEqual(new Date("2026-11-27T16:00:00Z"));
    expect(serie.reduce((n, b) => n + b.requests, 0)).toBe(10);
  });
});

describe("sortClients", () => {
  it("pone las claves activas primero y ordena por nombre", () => {
    const orden = sortClients([
      { name: "Beta", scopes: [], quota_per_minute: 1, status: "revoked" },
      { name: "zeta", scopes: [], quota_per_minute: 1, status: "active" },
      { name: "Alfa", scopes: [], quota_per_minute: 1, status: "active" },
    ]).map((c) => c.name);
    expect(orden).toEqual(["Alfa", "zeta", "Beta"]);
  });
});
