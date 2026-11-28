// Cabecera de la ficha (FE-64): requisitos para aprobar como cadena, aprobación con su motivo cuando está bloqueada y retiro.
// La aprobación es sensible: pide el segundo factor y se reintenta sola (D-09).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Archive, ShieldCheck } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { TotpCancelled } from "../identity/TotpDialog";
import { Toast } from "../notifications/parts";
import { approveVersion, retireVersion, type ModelVersion } from "./api";
import { ConfirmDialog } from "./ConfirmDialog";
import { errorText } from "./format";
import { mkeys } from "./hooks";
import { missingForApproval, STATUS_TONE, versionName } from "./model";
import { StageChain, type Stage } from "./StageChain";

export type Guard = <T>(accion: () => Promise<T>) => Promise<T>;

function gates(v: ModelVersion): Stage[] {
  const falta = missingForApproval(v);
  const paso = (id: "file" | "signature" | "metrics", done: Stage["detail"], todo: Stage["detail"]): Stage => {
    const pendiente = falta.includes(id);
    return {
      id,
      title: t(`models.gate.${id}`),
      state: t(pendiente ? "models.gate.todo" : "models.gate.done"),
      tone: pendiente ? "idle" : "ok",
      detail: pendiente ? todo : done,
    };
  };
  const archivo = paso("file", t("models.gate.fileDone"), t("models.gate.fileTodo"));
  if (v.artifact_status === "mismatch")
    Object.assign(archivo, { state: t("models.gate.bad"), tone: "critical", detail: t("models.gate.fileBad") });
  const aprobada = v.status === "approved";
  const retirada = v.status === "retired";
  const detalle = aprobada
    ? "models.gate.approvalDone"
    : retirada
      ? "models.gate.approvalRetired"
      : falta.length === 0
        ? "models.gate.approvalReady"
        : "models.gate.approvalTodo";
  return [
    archivo,
    paso("signature", t("models.gate.signDone"), t("models.gate.signTodo")),
    paso("metrics", t("models.gate.metricsDone"), t("models.gate.metricsTodo")),
    {
      id: "approval",
      title: t("models.gate.approval"),
      state: aprobada ? t("models.gate.done") : retirada ? t("models.status.retired") : t("models.gate.todo"),
      tone: aprobada ? "ok" : !retirada && falta.length === 0 ? "active" : "idle",
      detail: t(detalle),
    },
  ];
}

export function VersionSummary({ version, run }: { version: ModelVersion; run: Guard }) {
  const cliente = useQueryClient();
  const id = version.model_version_id ?? "";
  const falta = missingForApproval(version);
  const [confirmando, setConfirmando] = useState(false);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const refrescar = () => void cliente.invalidateQueries({ queryKey: mkeys.versions });
  const aprobar = useMutation({
    mutationFn: () => run(() => approveVersion(id)),
    onSuccess: () => {
      setAviso({ text: t("models.approve.done") });
      refrescar();
    },
    onError: (e) => {
      if (!(e instanceof TotpCancelled)) setAviso({ text: errorText(e, "models.err.approve"), error: true });
    },
  });
  const retirar = useMutation({
    mutationFn: () => retireVersion(id),
    onSuccess: () => {
      setAviso({ text: t("models.retire.done") });
      refrescar();
    },
    onError: (e) => setAviso({ text: errorText(e, "models.err.retire"), error: true }),
  });
  const enUso = (version.active_nodes ?? 0) > 0;

  return (
    <div className="grid gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card">
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="min-w-0 text-base font-semibold break-words text-fg">{versionName(version)}</h2>
        <Badge tone={STATUS_TONE[version.status]}>{t(`models.status.${version.status}`)}</Badge>
        {version.counter ? (
          <span className="num text-xs text-fg-3">{t("models.detail.number", { n: version.counter })}</span>
        ) : null}
      </div>
      <StageChain stages={gates(version)} label={t("models.gate.title")} />
      <div className="flex flex-wrap items-center gap-2">
        {version.status === "candidate" ? (
          <Button
            disabled={falta.length > 0 || aprobar.isPending}
            aria-describedby={falta.length > 0 ? "approve-why" : undefined}
            onClick={() => aprobar.mutate()}
          >
            <ShieldCheck size={14} aria-hidden="true" />
            {t(aprobar.isPending ? "models.approving" : "models.approve")}
          </Button>
        ) : null}
        {version.status !== "retired" ? (
          <Button
            variant="outline"
            disabled={enUso || retirar.isPending}
            aria-describedby={enUso ? "retire-why" : undefined}
            onClick={() => setConfirmando(true)}
          >
            <Archive size={14} aria-hidden="true" />
            {t("models.retire")}
          </Button>
        ) : null}
      </div>
      {version.status === "candidate" && falta.length > 0 ? (
        <p id="approve-why" className="text-xs text-fg-2">
          {t("models.approve.blocked", { what: falta.map((f) => t(`models.approve.${f}`)).join(", ") })}
        </p>
      ) : null}
      {version.status !== "retired" && enUso ? (
        <p id="retire-why" className="text-xs text-fg-2">
          {t("models.retire.blocked")}
        </p>
      ) : null}
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
      <ConfirmDialog
        open={confirmando}
        title={t("models.retire.title", { name: versionName(version) })}
        hint={t("models.retire.hint")}
        confirm={t("models.retire.confirm")}
        onConfirm={() => retirar.mutate()}
        onClose={() => setConfirmando(false)}
      />
    </div>
  );
}
