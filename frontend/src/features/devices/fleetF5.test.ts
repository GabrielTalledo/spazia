// Reglas puras de la flota de F5: perfiles de modo (límites y vista previa), tonos de certificado, etapas y rotación.
import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../i18n";
import { fleetMessages } from "../../i18n/es/fleet";
import { certTone, deploymentStages, isFinished } from "./fleetModel";
import { describeChanges, validateProfile, type ProfileDraft } from "./profileModel";
import { rotationStages } from "./RotationProgress";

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
