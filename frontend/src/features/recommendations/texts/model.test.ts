// Editor de consejos: variables admitidas, largo, vista previa y cambios pendientes.
import { describe, expect, it } from "vitest";
import { changed, segments, validateText } from "./model";

describe("validateText", () => {
  it("acepta las variables del núcleo", () => {
    expect(validateText("Usa protector: UV {iuv}, {temperatura} °C")).toBeNull();
  });
  it("rechaza vacío, largo excesivo y variables desconocidas", () => {
    expect(validateText("  ")?.key).toBe("recsTexts.err.empty");
    expect(validateText("x".repeat(281))?.key).toBe("recsTexts.err.long");
    expect(validateText("Hoy {viento}")).toEqual({ key: "recsTexts.err.var", params: { var: "{viento}" } });
  });
});

describe("segments y changed", () => {
  it("resalta solo las variables válidas", () => {
    expect(segments("UV {iuv} y {otra}")).toEqual([
      { text: "UV " },
      { text: "{iuv}", variable: "iuv" },
      { text: " y " },
      { text: "{otra}" },
    ]);
  });
  it("envía solo lo cambiado", () => {
    expect(changed({ a: "1", b: "2" }, { a: "1", b: "3" })).toEqual([{ recommendation_code: "b", text: "3" }]);
  });
});
