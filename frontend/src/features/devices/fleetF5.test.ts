// Reglas puras de la flota de F5: perfiles de modo (límites y vista previa), tonos de certificado, etapas y rotación.
import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { fleetMessages } from "../../i18n/es/fleet";
import type { AgentDeployment, FleetHealth } from "./fleetApi";
import {
  certTone,
  computedText,
  deploymentStages,
  isFinished,
  leftText,
  stageProgress,
  unassignedCounts,
} from "./fleetModel";
import { describeChanges, validateProfile, type ProfileDraft } from "./profileModel";
import { rotationStages } from "./RotationProgress";

registerMessages(devicesMessages);
registerMessages(fleetMessages);

const NORMAL: ProfileDraft = {
  reading_interval_s: 60,
  heartbeat_interval_s: 60,
  capture_interval_s: 300,
  display_template: "standard",
};

describe("perfiles de modo", () => {
  it("acepta los límites del contrato y la foto en pausa", () => {
    expect(validateProfile(NORMAL)).toEqual({});
    expect(validateProfile({ ...NORMAL, capture_interval_s: null, reading_interval_s: 10 })).toEqual({});
  });

  it("rechaza valores fuera de rango o no enteros", () => {
    const errores = validateProfile({
      ...NORMAL,
      reading_interval_s: 9,
      heartbeat_interval_s: 601,
      capture_interval_s: 10.5,
    });
    expect(Object.keys(errores)).toEqual(["reading_interval_s", "heartbeat_interval_s", "capture_interval_s"]);
  });

  it("describe solo lo que cambia", () => {
    expect(describeChanges(NORMAL, NORMAL)).toEqual([]);
    expect(describeChanges(NORMAL, { ...NORMAL, capture_interval_s: null })).toEqual([
      {
        field: t("fleetOps.profiles.capture"),
        from: t("fleetOps.profiles.seconds", { n: 300 }),
        to: t("fleetOps.profiles.paused"),
      },
    ]);
  });
});

describe("certificados y actualizaciones", () => {
  it("avisa a 30 días y marca crítico a 7", () => {
    expect([31, 30, 8, 7, 0].map(certTone)).toEqual(["ok", "warn", "warn", "alert", "alert"]);
  });

  it("sigue la rotación paso a paso y señala dónde falló", () => {
    expect(rotationStages("requested").map((e) => e.tone)).toEqual(["active", "idle", "idle", "idle"]);
    expect(rotationStages("succeeded").map((e) => e.tone)).toEqual(["ok", "ok", "ok", "ok"]);
    expect(rotationStages("failed").map((e) => e.tone)).toEqual(["ok", "ok", "critical", "idle"]);
  });

  it("arma la cadena de etapas con sus conteos", () => {
    const etapas = deploymentStages({
      agent_deployment_id: "d",
      version: "1.0.0",
      abort_failure_ratio: 0.1,
      state: "aborted",
      stages: [
        { stage: 1, node_ids: ["a"], status: "failed", failed_count: 1, total_count: 1 },
        { stage: 2, node_ids: ["b", "c"] },
      ],
    });
    expect(etapas.map((e) => e.tone)).toEqual(["critical", "idle"]);
    expect(etapas[1].detail).toBe(t("fleetOps.deploy.stageCount", { total: 2, failed: 0 }));
    expect(isFinished("aborted")).toBe(true);
    expect(isFinished("awaiting_promotion")).toBe(false);
  });
});

describe("salud por espacio", () => {
  const cuenta = (total: number, online: number, offline: number) => ({
    total,
    online,
    offline,
    with_alarm: 0,
    outdated_agent: 0,
    cert_expiring: 0,
    quarantined: 0,
    maintenance: 0,
  });
  const salud = (globales: ReturnType<typeof cuenta>): FleetHealth => ({
    ...globales,
    latest_agent_version: "1.4.0",
    by_space: [
      { space_id: "a", space_name: "Cancha", ...cuenta(2, 1, 1) },
      { space_id: "b", space_name: "Piscina", ...cuenta(1, 1, 0) },
    ],
    computed_at: "2026-12-02T15:00:00Z",
  });

  it("lo que los totales suman por encima de las filas queda sin espacio asignado, columna por columna", () => {
    expect(unassignedCounts(salud({ ...cuenta(5, 2, 3), cert_expiring: 1 }))).toEqual({
      ...cuenta(2, 0, 2),
      cert_expiring: 1,
    });
  });

  it("si las filas ya suman el total no hay fila adicional", () => {
    expect(unassignedCounts(salud(cuenta(3, 2, 1)))).toBeNull();
  });

  it("por debajo de 10 s el cálculo es reciente y después dice su antigüedad", () => {
    const iso = "2026-12-02T15:00:00Z";
    expect(computedText(iso, Date.parse(iso) + 9_999)).toBe(t("fleetOps.health.justNow"));
    expect(computedText(iso, Date.parse(iso) - 2_000)).toBe(t("fleetOps.health.justNow"));
    expect(computedText(iso, Date.parse(iso) + 45_000)).toBe(
      t("fleetOps.health.computed", { age: t("devices.age.seconds", { n: 45 }) }),
    );
  });

  it("cuenta las etapas terminadas y da por completas todas las de una actualización completada", () => {
    const base = {
      stages: [
        { stage: 1, node_ids: ["a"], status: "succeeded" },
        { stage: 2, node_ids: ["b"] },
      ],
      state: "in_progress",
    } as unknown as AgentDeployment;
    expect(stageProgress(base)).toEqual({ done: 1, total: 2 });
    expect(stageProgress({ ...base, state: "succeeded" })).toEqual({ done: 2, total: 2 });
  });

  it("el tiempo restante de un certificado distingue singular, plural y vencido", () => {
    expect([2, 1, 0].map(leftText)).toEqual([
      t("fleetOps.certs.daysLeft", { n: 2 }),
      t("fleetOps.certs.dayLeft"),
      t("fleetOps.certs.expired"),
    ]);
  });
});
