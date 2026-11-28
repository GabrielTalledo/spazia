// Avance de un despliegue escalonado (FE-65, SPEC-023 R6, R7, R13): etapas canario → resto, cuenta por estado, detalle por
// nodo con el motivo en palabras y detención con confirmación mientras siga en curso.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { OctagonX, TriangleAlert, X } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Toast } from "../notifications/parts";
import { abortRollout, type ModelDeployment, type ModelRollout } from "./api";
import { ConfirmDialog } from "./ConfirmDialog";
import { countNodes, errorText, formatWhen } from "./format";
import { mkeys, useRollout } from "./hooks";
import { DEPLOYMENT_TONE, isOpen, isRunning, resultKey, ROLLOUT_TONE } from "./model";
import { StageChain, type Stage, type StageTone } from "./StageChain";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg align-top";

function groupTone(deps: ModelDeployment[]): StageTone {
  if (deps.some(isRunning)) return "active";
  if (deps.some((d) => d.status === "failed" || d.status === "rejected")) return "critical";
  if (deps.some((d) => d.status === "rolled_back" || d.status === "expired" || d.status === "aborted")) return "warn";
  return "ok";
}

function stages(r: ModelRollout, nodeName: (id: string) => string): Stage[] {
  const canario = r.deployments.filter((d) => d.node_id === r.canary_node_id);
  const resto = r.deployments.filter((d) => d.node_id !== r.canary_node_id);
  const estado = (deps: ModelDeployment[]) =>
    deps.length === 1
      ? t(`models.dep.${deps[0].status}`)
      : t("models.roll.count", { done: deps.filter((d) => !isRunning(d)).length, total: deps.length });
  const enCurso = isOpen(r.state);
  const sinResto = resto.length === 0;
  const esperando = r.state === "canary" && !sinResto;
  const omitido = !enCurso && resto.length > 0 && resto.every((d) => d.status === "aborted");
  return [
    {
      id: "canary",
      title: t("models.roll.canary"),
      state: canario.length ? estado(canario) : t("models.unknown"),
      tone: canario.length ? groupTone(canario) : "idle",
      detail: nodeName(r.canary_node_id),
    },
    {
      id: "rest",
      title: t("models.roll.rest"),
      state: sinResto
        ? t("models.roll.restNone")
        : esperando
          ? t("models.gate.todo")
          : omitido
            ? t("models.roll.restSkipped")
            : estado(resto),
      tone: sinResto || esperando || omitido ? "idle" : groupTone(resto),
      detail: esperando ? t("models.roll.restWaiting") : sinResto ? undefined : countNodes(resto.length),
    },
    {
      id: "result",
      title: t("models.roll.result"),
      state: enCurso ? t("models.roll.resultRunning") : t(`models.state.${r.state}`),
      tone: enCurso ? "idle" : r.state === "succeeded" ? "ok" : r.state === "failed" ? "critical" : "warn",
      detail: r.abort_reason ? t(`models.reason.${r.abort_reason}`) : undefined,
    },
  ];
}

function Counts({ deployments }: { deployments: ModelDeployment[] }) {
  const cuenta = new Map<ModelDeployment["status"], number>();
  for (const d of deployments) cuenta.set(d.status, (cuenta.get(d.status) ?? 0) + 1);
  return (
    <ul aria-label={t("models.roll.progress")} className="flex flex-wrap gap-1">
      {[...cuenta].map(([estado, n]) => (
        <li key={estado}>
          <Badge tone={DEPLOYMENT_TONE[estado]}>
            {t(`models.dep.${estado}`)}
            <span className="num">{n}</span>
          </Badge>
        </li>
      ))}
    </ul>
  );
}

function Nodes({ rollout, nodeName }: { rollout: ModelRollout; nodeName: (id: string) => string }) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("models.roll.progress")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("models.roll.progress")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {(["node", "stage", "state", "detail"] as const).map((c) => (
              <th key={c} scope="col" className={TH}>
                {t(`models.roll.col.${c}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {rollout.deployments.map((d) => {
            const motivo = resultKey(d.result_code);
            return (
              <tr key={d.model_deployment_id} className="h-8 hover:bg-hover">
                <th scope="row" className={`${TD} text-left font-medium`}>
                  {nodeName(d.node_id)}
                </th>
                <td className={`${TD} text-fg-2`}>
                  {t(d.node_id === rollout.canary_node_id ? "models.roll.stage.canary" : "models.roll.stage.rest")}
                </td>
                <td className={TD}>
                  <Badge tone={DEPLOYMENT_TONE[d.status]} className="datum-flash" key={d.status}>
                    {t(`models.dep.${d.status}`)}
                  </Badge>
                </td>
                <td className={`${TD} text-xs text-fg-2`}>
                  {motivo ? t(motivo) : d.finished_at ? formatWhen(d.finished_at) : ""}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

export function RolloutPanel({
  rolloutId,
  versionLabel,
  nodeName,
  onClose,
}: {
  rolloutId: string;
  versionLabel: (id: string) => string;
  nodeName: (id: string) => string;
  onClose: () => void;
}) {
  const consulta = useRollout(rolloutId);
  const cliente = useQueryClient();
  const [confirmando, setConfirmando] = useState(false);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const detener = useMutation({
    mutationFn: () => abortRollout(rolloutId),
    onSuccess: () => setAviso({ text: t("models.roll.aborted") }),
    onError: (e) => setAviso({ text: errorText(e, "models.roll.abortConflict"), error: true }),
    onSettled: () => void cliente.invalidateQueries({ queryKey: mkeys.all }),
  });
  const cerrar = (
    <Button variant="ghost" size="icon" aria-label={t("models.roll.close")} onClick={onClose}>
      <X size={16} aria-hidden="true" />
    </Button>
  );

  if (consulta.status === "pending") return <Skeleton className="h-72" />;
  if (consulta.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("models.roll.loadError")}
        hint={t("state.errorHint")}
        action={
          <div className="flex gap-2">
            <Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>
            {cerrar}
          </div>
        }
      />
    );
  const r = consulta.data;
  const titulo = t("models.roll.title", {
    op: t(`models.op.${r.operation}`),
    name: versionLabel(r.model_version_id),
  });
  return (
    <section
      aria-label={titulo}
      className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex items-center gap-2">
        <h2 className="min-w-0 flex-1 text-base font-semibold break-words text-fg">{titulo}</h2>
        <span role="status">
          <Badge tone={ROLLOUT_TONE[r.state]}>{t(`models.state.${r.state}`)}</Badge>
        </span>
        {cerrar}
      </div>
      <p className="num text-xs text-fg-3">
        {t("models.roll.started", { date: formatWhen(r.created_at) })}
        {r.finished_at ? `. ${t("models.roll.finished", { date: formatWhen(r.finished_at) })}` : ""}
      </p>
      <StageChain stages={stages(r, nodeName)} label={t("models.roll.progress")} />
      <Counts deployments={r.deployments} />
      <Nodes rollout={r} nodeName={nodeName} />
      {isOpen(r.state) ? (
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" disabled={detener.isPending} onClick={() => setConfirmando(true)}>
            <OctagonX size={14} aria-hidden="true" />
            {t("models.roll.abort")}
          </Button>
          <span className="text-xs text-fg-3">{t("models.roll.live")}</span>
        </div>
      ) : null}
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
      <ConfirmDialog
        open={confirmando}
        title={t("models.roll.abortTitle")}
        hint={t("models.roll.abortHint")}
        confirm={t("models.roll.abort")}
        onConfirm={() => detener.mutate()}
        onClose={() => setConfirmando(false)}
      />
    </section>
  );
}
