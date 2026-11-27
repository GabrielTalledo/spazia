// Prueba de la agrupación de filas repetidas del historial (A6): solo seguidas, del mismo segundo y con los mismos datos.
import { describe, expect, it } from "vitest";
import { agrupar } from "./AuditView";
import type { AuditEntry } from "./api";

const fila = (id: string, ts: string, action = "identity.test_session.issued"): AuditEntry =>
  ({ audit_log_id: id, ts, action, actor_id: null, space_id: null, reason: null }) as AuditEntry;

describe("agrupar", () => {
  it("une las repeticiones del mismo segundo y separa las demás", () => {
    const g = agrupar([
      fila("1", "2026-11-27T10:00:00.100Z"),
      fila("2", "2026-11-27T10:00:00.900Z"),
      fila("3", "2026-11-27T10:00:00.950Z"),
      fila("4", "2026-11-27T10:00:01.000Z"),
      fila("5", "2026-11-27T10:00:01.100Z", "space.create"),
    ]);
    expect(g.map((x) => x.veces)).toEqual([3, 1, 1]);
  });
});
