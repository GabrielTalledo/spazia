// Prueba del presupuesto: 141 kB falla, 139 kB pasa y un recurso sobre su tope falla.
import { describe, expect, it } from "vitest";
import { evaluate, graphFiles } from "./budget.mjs";

describe("evaluate", () => {
  it("falla con 141 kB de js+css", () => {
    expect(evaluate({ js: 135, css: 21, font: 0 }).length).toBeGreaterThan(0);
  });
  it("pasa con 139 kB de js+css", () => {
    expect(evaluate({ js: 119, css: 20, font: 10 })).toEqual([]);
  });
  it("la suma falla por sí sola cuando los topes individuales caben", () => {
    const holgados = { js: 200, css: 200, font: 50, total: 140 };
    expect(evaluate({ js: 100, css: 41, font: 0 }, holgados)).toHaveLength(1);
    expect(evaluate({ js: 100, css: 39, font: 0 }, holgados)).toEqual([]);
  });
  it("falla si un recurso supera su tope aunque la suma quepa", () => {
    expect(evaluate({ js: 136, css: 1, font: 0 })).toHaveLength(1);
    expect(evaluate({ js: 10, css: 21, font: 0 })).toHaveLength(1);
    expect(evaluate({ js: 10, css: 1, font: 51.01 })).toHaveLength(1);
    expect(evaluate({ js: 10, css: 1, font: 51 })).toEqual([]);
  });
});

describe("graphFiles", () => {
  const manifest = {
    "index.html": { file: "a.js", isEntry: true, imports: ["v.js"], css: ["a.css"], dynamicImports: ["l.js"] },
    "v.js": { file: "v.js", assets: ["f.woff2"] },
    "l.js": { file: "l-lazy.js", css: ["lazy.css"] },
  };
  it("cuenta solo el grafo estático", () => {
    const g = graphFiles(manifest);
    expect([...g.js].sort()).toEqual(["a.js", "v.js"]);
    expect([...g.css]).toEqual(["a.css"]);
    expect([...g.font]).toEqual(["f.woff2"]);
  });
});
