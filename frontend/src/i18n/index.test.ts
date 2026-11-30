import { describe, expect, it } from "vitest";
import { registerMessages, t, type Key } from "./index";

const clave = "ejemplo.cantidad" as Key;
registerMessages({ [clave]: "Hasta {n|día|días} atrás ({quien})" });

describe("t() con cantidades", () => {
  it("concuerda la palabra con la cantidad", () => {
    expect(t(clave, { n: 1, quien: "Ana" })).toBe("Hasta 1 día atrás (Ana)");
    expect(t(clave, { n: 0, quien: "Ana" })).toBe("Hasta 0 días atrás (Ana)");
    expect(t(clave, { n: "1 200", quien: "Ana" })).toBe("Hasta 1 200 días atrás (Ana)");
  });
});
