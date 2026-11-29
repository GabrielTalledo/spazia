// Avance de una actualización por etapas (FE-57, D-07, R8 a R12): cadena de etapas, avance total, estado de cada nodo,
// paso manual y detención. Se despliega en la propia lista para no apilar un panel sobre el diálogo del segundo factor.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CircleStop, Forward } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { StatusPill } from "../../components/ui/StatusPill";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { problemCode } from "../identity/http";
import { TotpCancelled } from "../identity/TotpDialog";
import { StageChain } from "../models/StageChain";
import { abortDeployment, getDeployment, promoteDeployment, type AgentDeployment } from "./fleetApi";
import { abortReasonKey, deploymentStages, isFinished, NODE_TONE } from "./fleetModel";

type Guardia = <T>(accion: () => Promise<T>) => Promise<T>;

interface Props {
  deployment: AgentDeployment;
  names: Map<string, string>;
  run: Guardia;
}

export function DeploymentDetail({ deployment, names, run }: Props) {
  const cliente = useQueryClient();
  const [confirmar, setConfirmar] = useState(false);
  const clave = ["devices", "deployment", deployment.agent_deployment_id] as const;
  const consulta = useQuery({
    queryKey: clave,
    queryFn: ({ signal }) => getDeployment(deployment.agent_deployment_id, { signal }),
    refetchInterval: (q) => (q.state.data && isFinished(q.state.data.state) ? false : 5000),
  });
  const accion = useMutation({
    mutationFn: (tipo: "promote" | "abort") =>
      run(() => (tipo === "promote" ? promoteDeployment : abortDeployment)(deployment.agent_deployment_id)),
    onSuccess: (d) => {
      cliente.setQueryData(clave, d);
      void cliente.invalidateQueries({ queryKey: ["devices", "deployments"] });
    },
    onError: () => void cliente.invalidateQueries({ queryKey: clave }),
  });
  if (consulta.status === "pending") return <Skeleton className="h-32" />;
  if (consulta.status === "error")
    return (
      <p role="alert" className="text-sm text-critical-fg">
        {t("fleetOps.deploy.detailError")}
      </p>
    );
  const d = consulta.data;
  const nodos = d.nodes ?? [];
  const total = d.stages.reduce((n, e) => n + (e.total_count ?? e.node_ids.length), 0);
  const alDia = nodos.filter((n) => n.status === "active").length;
  const texto = t("fleetOps.deploy.progressText", { done: alDia, total });
  const codigo = problemCode(accion.error);
  return (
    <div className="grid gap-2 rounded-control border border-border bg-sunken p-(--pad-card)">
      <StageChain label={t("fleetOps.deploy.chain")} stages={deploymentStages(d)} />
      <div className="flex flex-wrap items-center gap-2">
        <Progress
          value={alDia}
          max={Math.max(1, total)}
          tone={d.state === "aborted" || d.state === "failed" ? "critical" : "accent"}
          aria-label={t("fleetOps.deploy.progress")}
          aria-valuetext={texto}
          className="min-w-24 flex-1 bg-surface"
        />
        <span className="num text-sm text-fg">{texto}</span>
      </div>
      <p className="text-xs text-fg-2">{t("fleetOps.deploy.rule", { pct: d.abort_threshold_pct ?? 10 })}</p>
      {d.abort_reason ? (
        <p role="status" className="text-sm font-medium text-critical-fg">
          {t(abortReasonKey(d.abort_reason))}
        </p>
      ) : null}
      {nodos.length ? (
        <ul aria-label={t("fleetOps.deploy.nodes")} className="grid gap-x-3 sm:grid-cols-2">
          {nodos.map((n) => (
            <li key={n.node_id} className="flex min-h-7 items-center justify-between gap-2 text-sm">
              <span className="truncate text-fg">{names.get(n.node_id) ?? t("devices.sheet.label")}</span>
              <StatusPill tone={NODE_TONE[n.status]}>{t(`fleetOps.deploy.node.${n.status}`)}</StatusPill>
            </li>
          ))}
        </ul>
      ) : null}
      {isFinished(d.state) ? null : (
        <div className="flex flex-wrap gap-2">
          {d.state === "awaiting_promotion" ? (
            <Button disabled={accion.isPending} onClick={() => accion.mutate("promote")}>
              <Forward size={14} aria-hidden="true" />
              {t("fleetOps.deploy.promote")}
            </Button>
          ) : null}
          <Button variant="outline" disabled={accion.isPending} onClick={() => setConfirmar(true)}>
            <CircleStop size={14} aria-hidden="true" />
            {t("fleetOps.deploy.abort")}
          </Button>
        </div>
      )}
      {accion.isError && !(accion.error instanceof TotpCancelled) ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(
            codigo === "deployment_not_awaiting"
              ? "fleetOps.deploy.err.notAwaiting"
              : codigo === "deployment_finished"
                ? "fleetOps.deploy.err.finished"
                : "fleetOps.deploy.err.generic",
          )}
        </p>
      ) : null}
      <Dialog
        open={confirmar}
        title={t("fleetOps.deploy.abortTitle")}
        description={t("fleetOps.deploy.abortBody")}
        onClose={() => setConfirmar(false)}
        footer={
          <>
            <Button type="button" variant="outline" onClick={() => setConfirmar(false)}>
              {t("fleetOps.deploy.abortKeep")}
            </Button>
            <Button
              type="button"
              onClick={() => {
                setConfirmar(false);
                accion.mutate("abort");
              }}
            >
              {t("fleetOps.deploy.abortConfirm")}
            </Button>
          </>
        }
      />
    </div>
  );
}
