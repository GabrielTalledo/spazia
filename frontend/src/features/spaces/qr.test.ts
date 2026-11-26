// Codificador QR (FE-41): matriz de referencia contrastada con un codificador independiente y propiedades del estándar.
import { describe, expect, it } from "vitest";
import { encodeQr, qrPath } from "./qr";

const filas = (m: boolean[][]) => m.map((f) => f.map((b) => (b ? "1" : "0")).join(""));

// «A», corrección M, máscara 0: contrastada fuera de la prueba con otra implementación del estándar.
const REFERENCIA_A = [
  "111111100111001111111",
  "100000101011101000001",
  "101110100010001011101",
  "101110100100001011101",
  "101110101100101011101",
  "100000100010101000001",
  "111111101010101111111",
  "000000000001100000000",
  "101010100011000010010",
  "100111000100001000110",
  "010000101110100010001",
  "101010000110001000100",
  "101001101010101010101",
  "000000001111010101010",
  "111111100001011101111",
  "100000100101110111000",
  "101110101101011101101",
  "101110100000001000110",
  "101110101100100010001",
  "100000100110001000110",
  "111111101000101010111",
];

describe("encodeQr", () => {
  it("coincide con la matriz de referencia", () => {
    expect(filas(encodeQr("A", 0))).toEqual(REFERENCIA_A);
  });

  it("elige la versión mínima según la longitud en bytes", () => {
    expect(encodeQr("A")).toHaveLength(21);
    expect(encodeQr("https://spazia.example.org/panel?space=cancha-norte")).toHaveLength(33);
    expect(encodeQr("https://example.org/" + "z".repeat(190))).toHaveLength(57);
  });

  it("dibuja los tres patrones de buscador", () => {
    const m = encodeQr("https://spazia.example.org/map?space=parque-sur");
    const s = m.length;
    for (const [x, y] of [
      [0, 0],
      [s - 7, 0],
      [0, s - 7],
    ]) {
      expect(m[y][x] && m[y + 6][x + 6] && m[y + 3][x + 3] && !m[y + 1][x + 1]).toBe(true);
    }
  });

  it("rechaza textos que no caben en la versión 10", () => {
    expect(() => encodeQr("x".repeat(400))).toThrow(RangeError);
  });

  it("traza un cuadro por módulo oscuro con zona de silencio", () => {
    const m = encodeQr("A");
    expect(qrPath(m).split("M").length - 1).toBe(m.flat().filter(Boolean).length);
    expect(qrPath(m).startsWith("M4 4")).toBe(true);
  });
});
