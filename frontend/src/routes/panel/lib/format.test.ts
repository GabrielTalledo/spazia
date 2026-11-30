// Edad relativa compartida: por debajo de 10 s dice «hace un momento», nunca «hace 0 s» (CAMBIO-018).
import { describe, expect, it } from "vitest";
import { formatAge as edadNodo } from "../../../features/devices/model";
import { registerMessages } from "../../../i18n";
import { devicesMessages } from "../../../i18n/devices";
import { formatAge } from "./format";

registerMessages(devicesMessages);

describe("edad relativa", () => {
  it("lo reciente es «hace un momento»", () => {
    expect(formatAge(0)).toBe("hace un momento");
    expect(formatAge(9)).toBe("hace un momento");
    expect(formatAge(12)).toBe("hace 12 s");
  });
  it("la edad de un nodo sigue la misma regla", () => {
    const ahora = Date.parse("2026-11-30T15:00:10Z");
    expect(edadNodo("2026-11-30T15:00:10Z", ahora)).toBe("hace un momento");
    expect(edadNodo("2026-11-30T14:59:40Z", ahora)).toBe("hace 30 s");
  });
});
