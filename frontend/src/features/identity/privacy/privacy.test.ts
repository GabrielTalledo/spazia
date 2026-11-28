// Pruebas de «Privacidad» (FE-94): validación del nombre, plazos legibles y textos sin identificadores del servidor.
import { describe, expect, it } from "vitest";
import { nameIssue } from "./api";
import { mechanismLabel, termLabel } from "./RetentionPanel";
import { privacyMessages } from "./messages";

describe("nombre a mostrar", () => {
  it("acepta de 1 a 80 caracteres y rechaza vacío, largo y saltos de línea", () => {
    expect(nameIssue("Ana Quispe")).toBeNull();
    expect(nameIssue("a".repeat(80))).toBeNull();
    expect(nameIssue("   ")).toBe("privacy.name.empty");
    expect(nameIssue("a".repeat(81))).toBe("privacy.name.tooLong");
    expect(nameIssue("Ana\nQuispe")).toBe("privacy.name.invalid");
  });
});

describe("plazos de conservación", () => {
  it("muestra el plazo y el mecanismo en lenguaje de persona", () => {
    expect(termLabel(365)).toBe("365 días");
    expect(termLabel(null)).toBe("Mientras tu cuenta esté activa");
    expect(termLabel(0)).toBe("Al vencer la sesión");
    expect(mechanismLabel("partition_drop")).not.toMatch(/_/);
    expect(mechanismLabel("desconocido")).toBe("Se elimina al cumplirse el plazo");
  });
  it("el catálogo no deja identificadores ni siglas internas a la vista", () => {
    for (const texto of Object.values(privacyMessages)) expect(texto).not.toMatch(/[a-z]+_[a-z]+|ARCO|API|PATCH/);
  });
});
