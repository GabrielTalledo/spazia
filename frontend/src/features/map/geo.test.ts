// Geometría del polígono (FE-104, DLT-035): anillo, autointersección, distancia del nodo y proyección.
import { describe, expect, it } from "vitest";
import {
  areaM2,
  centroid,
  distanceToPolygonM,
  fitZoom,
  googleMapsUrl,
  insertAfter,
  nudge,
  project,
  removeVertex,
  ringOf,
  ringProblem,
  selfIntersects,
  squareAround,
  toGeojson,
  unproject,
  type LonLat,
} from "./geo";

const CENTRO: LonLat = [-77.03, -12.05];
const CUADRO = squareAround(CENTRO, 40);

describe("geo", () => {
  it("lee y escribe el GeoJSON cerrado", () => {
    const g = toGeojson(CUADRO);
    expect(g.coordinates[0]).toHaveLength(5);
    expect(g.coordinates[0][0]).toEqual(g.coordinates[0][4]);
    expect(ringOf(g)).toHaveLength(4);
    expect(ringOf(null)).toEqual([]);
    expect(ringOf({ type: "Point", coordinates: [1, 2] })).toEqual([]);
  });

  it("mide el área de un cuadro de 40 m", () => {
    expect(areaM2(CUADRO)).toBeGreaterThan(1590);
    expect(areaM2(CUADRO)).toBeLessThan(1610);
  });

  it("detecta el moño (bordes cruzados) y lo reporta como problema", () => {
    const [a, b, c, d] = CUADRO;
    const mono = [a, c, b, d];
    expect(selfIntersects(mono)).toBe(true);
    expect(ringProblem(mono)).toBe("crossing");
    expect(ringProblem(CUADRO)).toBeNull();
    expect(ringProblem(CUADRO.slice(0, 2))).toBe("tooFew");
    expect(ringProblem([CUADRO[0], CUADRO[0], CUADRO[1]])).toBe("repeated");
  });

  it("agrega en el punto medio y no baja de tres vértices", () => {
    expect(insertAfter(CUADRO, 0)).toHaveLength(5);
    const tres = removeVertex(CUADRO, 0);
    expect(tres).toHaveLength(3);
    expect(removeVertex(tres, 0)).toHaveLength(3);
  });

  it("mide la distancia del nodo al polígono", () => {
    expect(distanceToPolygonM(CENTRO, CUADRO)).toBe(0);
    const fuera = nudge(CENTRO, 0, 80);
    const d = distanceToPolygonM(fuera, CUADRO);
    expect(d).toBeGreaterThan(59);
    expect(d).toBeLessThan(61);
  });

  it("proyecta y desproyecta en Web Mercator", () => {
    const [lon, lat] = unproject(project(CENTRO, 17), 17);
    expect(lon).toBeCloseTo(CENTRO[0], 6);
    expect(lat).toBeCloseTo(CENTRO[1], 6);
    expect(fitZoom(CUADRO, 400, 300)).toBeGreaterThan(17);
  });

  it("enlaza Google Maps al centro", () => {
    const c = centroid(CUADRO);
    expect(c).not.toBeNull();
    expect(googleMapsUrl(c as LonLat)).toMatch(/query=-12\.050000,-77\.030000$/);
  });
});
