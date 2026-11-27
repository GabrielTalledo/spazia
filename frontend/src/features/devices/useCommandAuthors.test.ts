// Autoría de las órdenes en la auditoría IoT (FE-61): persona, plataforma o sin registro; nunca un identificador.
import { describe, expect, it } from "vitest";
import { resolveAuthor } from "./useCommandAuthors";

const actores = new Map<string, string | null>([
  ["c1", "u1"],
  ["c2", null],
  ["c3", "u9"],
]);
const nombres = new Map([["u1", "Ana Pérez"]]);

describe("resolveAuthor", () => {
  it("muestra el nombre de la persona que emitió la orden", () => {
    expect(resolveAuthor("c1", actores, nombres)).toEqual({ kind: "person", name: "Ana Pérez" });
  });
  it("atribuye a la plataforma la orden sin persona (regla o tarea)", () => {
    expect(resolveAuthor("c2", actores, nombres)).toEqual({ kind: "platform" });
  });
  it("no expone identificadores cuando falta el nombre o el registro", () => {
    expect(resolveAuthor("c3", actores, nombres)).toEqual({ kind: "unknown" });
    expect(resolveAuthor("c4", actores, nombres)).toEqual({ kind: "unknown" });
  });
});
