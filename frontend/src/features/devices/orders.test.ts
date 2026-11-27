// Reglas del reenvío de órdenes (SD-04, INV-08): solo mientras vigen y con menos de 3 reenvíos.
import { describe, expect, it } from "vitest";
import { canResend } from "./OrdersPanel";

const ahora = Date.parse("2026-01-01T10:00:00Z");
const vigente = "2026-01-01T10:01:00Z";

describe("canResend", () => {
  it("permite reenviar una orden enviada y vigente", () => {
    expect(canResend({ state: "sent", attempts: 1, expires_at: vigente }, ahora)).toBe(true);
  });
  it("no reenvía tras tres reenvíos", () => {
    expect(canResend({ state: "sent", attempts: 4, expires_at: vigente }, ahora)).toBe(false);
  });
  it("no reenvía una orden vencida ni una terminada", () => {
    expect(canResend({ state: "sent", attempts: 1, expires_at: "2026-01-01T09:59:00Z" }, ahora)).toBe(false);
    expect(canResend({ state: "expired", attempts: 1, expires_at: vigente }, ahora)).toBe(false);
    expect(canResend({ state: "succeeded", attempts: 1, expires_at: vigente }, ahora)).toBe(false);
  });
});
