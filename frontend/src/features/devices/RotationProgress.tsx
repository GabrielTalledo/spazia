// Avance de una rotación de certificado (FE-54, R5 y R6): pedido, firma, conexión con el nuevo y revocación del anterior,
// con la cadena de etapas ya usada en Modelos; si falla, se dice que el nodo sigue publicando con el anterior.
import { useQuery } from "@tanstack/react-query";
import { KeyRound, X } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { StageChain, type Stage, type StageTone } from "../models/StageChain";
import { Module } from "../notifications/parts";
import { getRotation, type CertificateRotation } from "./fleetApi";
import { rotationCodeKey } from "./fleetModel";

const PASOS = ["request", "sign", "install", "revoke"] as const;
const ORDEN: Record<CertificateRotation["status"], number> = {
  requested: 0,
  csr_received: 1,
  issued: 2,
  succeeded: 4,
  failed: 2,
  expired: 2,
};

export const rotationFailed = (s: CertificateRotation["status"]) => s === "failed" || s === "expired";

export function rotationStages(status: CertificateRotation["status"]): Stage[] {
  const hecho = ORDEN[status];
  return PASOS.map((paso, i) => {
    const [tone, texto]: [StageTone, "done" | "running" | "waiting" | "failed"] =
      i < hecho
        ? ["ok", "done"]
        : i === hecho && rotationFailed(status)
          ? ["critical", "failed"]
          : i === hecho
            ? ["active", "running"]
            : ["idle", "waiting"];
    return { id: paso, title: t(`fleetOps.rotation.${paso}`), state: t(`fleetOps.rotation.${texto}`), tone };
  });
}

export function RotationProgress({
  rotation,
  name,
  onClose,
}: {
  rotation: CertificateRotation;
  name: string;
  onClose: () => void;
}) {
  const consulta = useQuery({
    queryKey: ["devices", "rotation", rotation.rotation_id],
    queryFn: ({ signal }) => getRotation(rotation.node_id, rotation.rotation_id, { signal }),
    initialData: rotation,
    initialDataUpdatedAt: 0,
    refetchInterval: (q) => (q.state.data?.finished_at ? false : 3000),
  });
  const r = consulta.data;
  if (!r) return <Skeleton className="h-28" />;
  return (
    <Module
      title={t("fleetOps.rotation.title", { name })}
      icon={KeyRound}
      action={
        <Button variant="ghost" size="icon" aria-label={t("fleetOps.rotation.close")} onClick={onClose}>
          <X size={14} aria-hidden="true" />
        </Button>
      }
    >
      <StageChain label={t("fleetOps.rotation.chain")} stages={rotationStages(r.status)} />
      <p role="status" className={rotationFailed(r.status) ? "text-sm text-critical-fg" : "text-sm text-fg-2"}>
        {r.status === "succeeded" ? t("fleetOps.rotation.ok") : null}
        {rotationFailed(r.status)
          ? `${r.failure_code ? t(rotationCodeKey(r.failure_code)) : ""} ${t("fleetOps.rotation.fail")}`
          : null}
      </p>
      {consulta.isError ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("fleetOps.rotation.error")}
        </p>
      ) : null}
    </Module>
  );
}
