// Reglas de los datos abiertos: dirección web, mínimos de publicación y periodo de descarga (FE-90).
import { describe, expect, it } from "vitest";
import {
  coverageOf,
  datasetCreate,
  datasetDraft,
  datasetPatch,
  downloadRange,
  filterDatasets,
  periodSpans,
  slugify,
  validateDataset,
  variableUse,
  type Dataset,
} from "./model";

const draft = {
  ...datasetDraft(null),
  title: "Aire del parque",
  slug: "aire-del-parque",
  spaces: ["s1"],
  variables: ["temperature"],
  from: "2026-01-01",
};

describe("datos abiertos", () => {
  it("propone una dirección web sin tildes ni símbolos", () => {
    expect(slugify("  Ocupación: Cancha Nº 1 ")).toBe("ocupacion-cancha-n-1");
  });

  it("exige espacios, variables ambientales, mínimo de 5 y fechas en orden", () => {
    expect(validateDataset(draft)).toEqual({});
    const bad = { ...draft, spaces: [], variables: [], k: "4", to: "2025-01-01" };
    expect(Object.keys(validateDataset(bad)).sort()).toEqual(["k", "spaces", "to", "variables"]);
  });

  it("no cambia dirección, contenido ni detalle después de crear", () => {
    expect(datasetCreate(draft)).toMatchObject({ slug: "aire-del-parque", license: "CC-BY-4.0", k_min: 5 });
    expect(Object.keys(datasetPatch(draft))).not.toContain("slug");
    expect(Object.keys(datasetPatch({ ...draft, kind: "occupancy" }))).not.toContain("variables");
  });

  it("limita la descarga a 366 días", () => {
    expect(downloadRange({ from: "2020-01-01", to: "2024-12-31" }, new Date())).toEqual({
      from: "2024-01-01",
      to: "2024-12-31",
    });
    expect(downloadRange({ from: "2026-03-01" }, new Date("2026-03-10T12:00:00Z"))).toEqual({
      from: "2026-03-01",
      to: "2026-03-10",
    });
  });
});

describe("resúmenes de datos abiertos", () => {
  const set = (status: string, extra: Partial<Dataset> = {}) =>
    ({ status, space_ids: ["a"], variables: ["rh"], from: "2026-01-01", to: null, ...extra }) as Dataset;
  const list = [set("published"), set("draft", { variables: ["rh", "temp_c"] }), set("withdrawn")];

  it("muestra por omisión lo vigente y separa lo retirado", () => {
    expect(filterDatasets(list, "current").map((d) => d.status)).toEqual(["published", "draft"]);
    expect(filterDatasets(list, "withdrawn")).toHaveLength(1);
    expect(filterDatasets(list, "all")).toHaveLength(3);
  });

  it("cuenta la cobertura por espacio y las variables vigentes", () => {
    expect(coverageOf(list, "a")).toEqual({ published: 1, drafts: 1 });
    expect(variableUse(list)[0]).toEqual({ code: "rh", count: 2 });
  });

  it("ubica cada periodo dentro del eje común, sin salirse", () => {
    const spans = periodSpans(
      [set("published"), set("draft", { from: "2026-03-01" })],
      new Date("2026-05-01T12:00:00Z"),
    );
    expect(spans?.from).toBe("2026-01-01");
    for (const row of spans?.rows ?? []) expect(row.offset + row.width).toBeLessThanOrEqual(1.0001);
  });
});
