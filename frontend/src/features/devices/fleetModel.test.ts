import { describe, expect, it } from "vitest";
import type { DeviceNode } from "./fleetApi";
import { compareVersions, fleetHealth, latestVersion, toStages } from "./fleetModel";

const nodo = (p: Partial<DeviceNode>): DeviceNode => ({
  node_id: crypto.randomUUID(),
  hardware_model: "rpi5",
  has_camera: false,
  status: "active",
  online: true,
  agent_version: "1.4.2",
  config_sync: "in_sync",
  ...p,
});

describe("flota", () => {
  it("compara versiones por número y no por texto", () => {
    expect(compareVersions("1.10.0", "1.9.0")).toBeGreaterThan(0);
    expect(compareVersions("1.4.2", "1.4.2")).toBe(0);
    expect(compareVersions("raro", "0.0.1")).toBeLessThan(0);
  });
  it("la versión más reciente sale de los nodos vigentes", () => {
    const nodos = [nodo({}), nodo({ agent_version: "1.5.0" }), nodo({ agent_version: "9.9.9", status: "retired" })];
    expect(latestVersion(nodos)).toBe("1.5.0");
    expect(latestVersion([])).toBeNull();
  });
  it("resume la salud: en línea, con alarma, desactualizados y por aplicar; la baja no cuenta", () => {
    const resumen = fleetHealth([
      nodo({ agent_version: "1.5.0" }),
      nodo({ online: false }),
      nodo({ config_sync: "pending" }),
      nodo({ status: "retired", online: false }),
    ]);
    expect(resumen).toEqual({ total: 3, online: 2, alarm: 1, outdated: 2, pending: 1 });
  });
  it("reparte en etapas de tamaño fijo con el resto al final", () => {
    expect(toStages(["a", "b", "c", "d", "e"], 2)).toEqual([["a", "b"], ["c", "d"], ["e"]]);
    expect(toStages(["a"], 0)).toEqual([["a"]]);
  });
});
