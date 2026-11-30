// Formato de instantes (FE-95): hora de Lima y las preferencias de fecha y de 12 o 24 horas.
import { afterAll, beforeEach, describe, expect, it } from "vitest";
import { withPrefs } from "../../lib/prefsForTest";
import { formatInstant } from "../comms/model";
import { formatLima } from "./format";

const NOW = Date.parse("2026-11-30T23:00:00Z");
const plain = (text: string) => text.replace(/\s/g, " ");

describe("instantes en hora de Lima", () => {
  beforeEach(() => withPrefs({ dateFormat: "short" }));
  afterAll(() => withPrefs());

  it("usa fecha numérica y 24 horas por omisión", () => {
    withPrefs();
    expect(plain(formatLima("2026-11-30T21:33:00Z", false, NOW))).toBe("30/11, 16:33");
    expect(plain(formatLima("2026-12-06T09:05:00Z", false, NOW))).toBe("06/12, 04:05");
  });

  it("con la fecha corta usa el mes abreviado", () => {
    expect(plain(formatLima("2026-11-30T21:33:00Z", false, NOW))).toBe("30 nov., 16:33");
    expect(plain(formatLima("2026-12-06T09:05:00Z", false, NOW))).toBe("6 dic., 04:05");
  });

  it("respeta la preferencia de 12 horas", () => {
    expect(plain(formatLima("2026-11-30T21:33:00Z", true, NOW))).toBe("30 nov., 4:33 p. m.");
    expect(plain(formatLima("2026-11-30T05:10:00Z", true, NOW))).toBe("30 nov., 12:10 a. m.");
  });

  it("añade el año solo cuando no es el que corre", () => {
    expect(plain(formatLima("2025-03-02T15:00:00Z", false, NOW))).toContain("2025");
    expect(plain(formatLima("2026-03-02T15:00:00Z", false, NOW))).not.toContain("2026");
  });

  it("es el mismo formato en comunicaciones y encuestas", () => {
    expect(formatInstant).toBe(formatLima);
  });
});
