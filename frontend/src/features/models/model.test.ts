// Pruebas de las reglas de presentación de modelos (SPEC-023 R4, R11, R13).
import { describe, expect, it } from "vitest";
import type { ModelDeployment, ModelVersion } from "./api";
import { groupRollouts, missingForApproval, resultKey, rollbackTargets, summaryState } from "./model";

const version = (p: Partial<ModelVersion> = {}): ModelVersion => ({
  model_version_id: "v1",
  name: "people",
  version: "1.0.0",
  sha256: "a".repeat(64),
  status: "candidate",
  format: "ncnn",
  artifact_status: "verified",
  signature_status: "valid",
  metrics: {
    precision: 0.9,
    recall: 0.8,
    mae: 1,
    interval_coverage: 0.9,
    dataset_label: "local",
    evaluated_at: "2026-11-01",
  },
  ...p,
});

const dep = (n: number, p: Partial<ModelDeployment>): ModelDeployment => ({
  model_deployment_id: `d${n}`,
  model_version_id: "v1",
  node_id: "n1",
  status: "active",
  stage: 1,
  rollout_id: "r1",
  requested_at: `2026-11-0${n}T10:00:00Z`,
  ...p,
});

describe("requisitos para aprobar", () => {
  it("lista exactamente lo que falta", () => {
    expect(missingForApproval(version())).toEqual([]);
    expect(missingForApproval(version({ metrics: null }))).toEqual(["metrics"]);
    expect(
      missingForApproval(version({ artifact_status: "mismatch", signature_status: "missing", metrics: undefined })),
    ).toEqual(["file", "signature", "metrics"]);
  });
});

describe("historial de despliegues", () => {
  it("agrupa por despliegue con el más reciente primero", () => {
    const grupos = groupRollouts([dep(1, {}), dep(3, { rollout_id: "r2" }), dep(2, { node_id: "n2" })]);
    expect(grupos.map((g) => [g.rolloutId, g.deployments.length])).toEqual([
      ["r2", 1],
      ["r1", 2],
    ]);
  });
  it("resume el estado según sus nodos", () => {
    expect(summaryState([dep(1, {}), dep(2, { status: "deploying" })])).toBe("rolling");
    expect(summaryState([dep(1, { status: "rolled_back" })])).toBe("failed");
    expect(summaryState([dep(1, { status: "aborted" })])).toBe("aborted");
    expect(summaryState([dep(1, {})])).toBe("succeeded");
  });
  it("propone volver solo a la versión inmediatamente anterior de cada nodo", () => {
    const historial = [
      dep(1, { model_version_id: "v0", status: "superseded", node_id: "n1" }),
      dep(2, { model_version_id: "v1", status: "superseded", node_id: "n1" }),
      dep(3, { model_version_id: "v2", status: "active", node_id: "n1" }),
      dep(4, { model_version_id: "v2", status: "active", node_id: "n2" }),
    ];
    expect([...rollbackTargets(historial, "v2")]).toEqual([["v1", ["n1"]]]);
    expect(rollbackTargets(historial, "v0").size).toBe(0);
  });
  it("nunca deja pasar un código desconocido", () => {
    expect(resultKey("signature_invalid")).toBe("models.code.signature_invalid");
    expect(resultKey("algo_nuevo")).toBe("models.code.other");
    expect(resultKey(null)).toBeNull();
  });
});
