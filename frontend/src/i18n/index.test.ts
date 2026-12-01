import { describe, expect, it } from "vitest";
import { registerMessages, t, type Key } from "./index";
import { assistantMessages as assistant } from "./es/assistant";

const clave = "ejemplo.cantidad" as Key;
registerMessages({ [clave]: "Hasta {n|día|días} atrás ({quien})" });

describe("t() con cantidades", () => {
  it("concuerda la palabra con la cantidad", () => {
    expect(t(clave, { n: 1, quien: "Ana" })).toBe("Hasta 1 día atrás (Ana)");
    expect(t(clave, { n: 0, quien: "Ana" })).toBe("Hasta 0 días atrás (Ana)");
    expect(t(clave, { n: "1 200", quien: "Ana" })).toBe("Hasta 1 200 días atrás (Ana)");
  });
});

describe("textos del asistente", () => {
  it("escribe las horas con espacios duros y no con su código a la vista", () => {
    expect(Object.values(assistant).join(" ")).not.toContain("00a0");
    expect(assistant["assistant.suggest.slots"]).toContain("4:00 p. m.");
  });
});
