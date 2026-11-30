// Reglas de presentación de los activos (FE-26).
import { describe, expect, it } from "vitest";
import { ProblemError } from "../../api/http";
import { withPrefs } from "../../lib/prefsForTest";
import type { Asset } from "./api";
import {
  bodyOf,
  byLocation,
  countByStatus,
  draftOf,
  filterAssets,
  formatDay,
  missingData,
  nameInvalid,
  problemKey,
  recentlyChanged,
} from "./model";

const asset = (name: string, extra: Partial<Asset> = {}): Asset => ({
  name,
  kind: "furniture",
  status: "active",
  ...extra,
});
const LIST = [
  asset("Banca Ñandú", { serial: "BN-01" }),
  asset("Árbol", { kind: "vegetation", status: "out_of_service" }),
  asset("Farola", { kind: "lighting", status: "retired" }),
];

describe("modelo de activos (FE-26)", () => {
  it("filtra sin tildes por nombre y serie, y ordena por nombre", () => {
    expect(filterAssets(LIST, { text: "nandu" }).map((a) => a.name)).toEqual(["Banca Ñandú"]);
    expect(filterAssets(LIST, { text: "bn-01" })).toHaveLength(1);
    expect(filterAssets(LIST, { text: "" }).map((a) => a.name)).toEqual(["Árbol", "Banca Ñandú", "Farola"]);
    expect(filterAssets(LIST, { text: "", status: "retired", kind: "lighting" })).toHaveLength(1);
    expect(filterAssets(LIST, { text: "", status: "active", kind: "lighting" })).toHaveLength(0);
  });

  it("cuenta por estado", () => {
    expect(countByStatus(LIST)).toEqual({ active: 1, out_of_service: 1, retired: 1 });
  });

  it("valida el nombre y envía lo vacío como ausente", () => {
    expect(nameInvalid(draftOf())).toBe(true);
    expect(nameInvalid({ ...draftOf(), name: "x".repeat(121) })).toBe(true);
    expect(bodyOf({ ...draftOf(), name: " Banca " })).toEqual({
      name: "Banca",
      kind: "furniture",
      serial: null,
      installed_on: null,
      location_note: null,
    });
  });

  it("explica los rechazos y no desplaza las fechas de calendario", () => {
    expect(problemKey(new ProblemError(409, { code: "asset_name_taken" }))).toBe("assets.err.taken");
    expect(problemKey(new ProblemError(429, {}))).toBe("assets.err.busy");
    expect(problemKey(new Error("x"))).toBe("assets.err.server");
    expect(formatDay("2026-03-01")).toBe("01/03/2026");
    withPrefs({ dateFormat: "short" });
    expect(formatDay("2026-03-01")).toMatch(/^1 /);
    withPrefs();
  });
});

describe("resúmenes del inventario", () => {
  const item = (name: string, extra: Partial<Asset>) => ({ name, kind: "water", status: "active", ...extra }) as Asset;
  const list = [
    item("a", { location_note: "Norte", serial: "S1", updated_at: "2026-03-01T10:00:00Z" }),
    item("b", { location_note: " Norte ", installed_on: "2025-01-01", updated_at: "2026-03-03T10:00:00Z" }),
    item("c", { location_note: "Sur" }),
    item("d", { location_note: "Sur", status: "retired", updated_at: "2026-03-02T10:00:00Z" }),
  ];

  it("ordena los cambios recientes y omite lo que no tiene fecha", () => {
    expect(recentlyChanged(list, 2).map((a) => a.name)).toEqual(["b", "d"]);
  });

  it("cuenta datos por completar y ubicaciones solo de los activos en uso", () => {
    expect(missingData(list)).toEqual({ total: 3, location: 0, installed: 2, serial: 2 });
    expect(byLocation(list, 5)).toEqual([
      { place: "Norte", count: 2 },
      { place: "Sur", count: 1 },
    ]);
  });
});
