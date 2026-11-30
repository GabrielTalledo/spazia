// Vigencia y rotación de certificados (FE-54, R4 y R5): tabla por vencimiento, rotación con confirmación y segundo factor,
// avance en vivo e historial en un diálogo nativo (sin estilos en línea, que la política de contenido bloquea). Nunca se
// muestra el identificador ni material de clave.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { History, KeyRound, RefreshCw, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { StatusPill } from "../../components/ui/StatusPill";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t, type Key } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { problemCode } from "../identity/http";
import { TotpCancelled, useTotpGuard } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { certTone, formatDate, leftText, revokeReasonKey } from "./fleetModel";
import {
  listFleetCertificates,
  listNodeCertificates,
  rotateCertificate,
  type CertificateRotation,
  type NodeCertificate,
} from "./fleetApi";
import { useDeviceNodes } from "./hooks";
import { RotationProgress } from "./RotationProgress";

const KEY = ["devices", "certificates"] as const;
const PLAZOS: [number, Key][] = [
  [30, "fleetOps.certs.days30"],
  [90, "fleetOps.certs.days90"],
  [365, "fleetOps.certs.days365"],
];

const ERRORES: Record<string, Key> = {
  rotation_in_progress: "fleetOps.certs.err.inProgress",
  node_offline: "fleetOps.certs.err.offline",
  node_retired: "fleetOps.certs.err.retired",
};

function HistoryDialog({ nodeId, name, onClose }: { nodeId: string; name: string; onClose: () => void }) {
  const historia = useQuery({
    queryKey: [...KEY, nodeId],
    queryFn: ({ signal }) => listNodeCertificates(nodeId, { signal }),
  });
  return (
    <Dialog
      open
      size="md"
      title={t("fleetOps.certs.historyTitle", { name })}
      description={t("fleetOps.certs.historyHint")}
      onClose={onClose}
    >
      {historia.status === "pending" ? (
        <Skeleton className="h-24" />
      ) : historia.status === "error" ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("fleetOps.certs.historyError")}
        </p>
      ) : historia.data.items.length === 0 ? (
        <p className="text-sm text-fg-2">{t("fleetOps.certs.historyEmpty")}</p>
      ) : (
        <ul className="max-h-[50dvh] divide-y divide-border overflow-y-auto">
          {historia.data.items.map((c) => (
            <li key={c.certificate_id} className="grid gap-1 py-2 text-sm">
              <span className="flex flex-wrap items-center gap-2">
                <StatusPill tone={c.status === "active" ? "ok" : c.status === "pending" ? "warn" : "nodata"}>
                  {t(`fleetOps.certs.status.${c.status}`)}
                </StatusPill>
                {c.revoke_reason ? (
                  <span className="text-xs text-fg-2">{t(revokeReasonKey(c.revoke_reason))}</span>
                ) : null}
              </span>
              <span className="num text-fg-2">
                {t("fleetOps.certs.historyValid", { from: formatDate(c.not_before), to: formatDate(c.not_after) })}
              </span>
            </li>
          ))}
        </ul>
      )}
    </Dialog>
  );
}

export function CertificatesPanel() {
  const cliente = useQueryClient();
  const { names } = useDeviceNodes();
  const [dias, setDias] = useState(365);
  const [porRotar, setPorRotar] = useState<NodeCertificate | null>(null);
  const [historial, setHistorial] = useState<string | null>(null);
  const [rotacion, setRotacion] = useState<CertificateRotation | null>(null);
  const { run, dialog } = useTotpGuard();
  const lista = useQuery({
    queryKey: [...KEY, "fleet", dias],
    queryFn: ({ signal }) => listFleetCertificates(dias, { signal }),
    refetchInterval: 60_000,
  });
  const rotar = useMutation({
    mutationFn: (nodeId: string) => run(() => rotateCertificate(nodeId)),
    onSuccess: (r) => {
      setRotacion(r);
      void cliente.invalidateQueries({ queryKey: KEY });
    },
  });
  const nombre = (id: string) => names.get(id) ?? t("devices.sheet.label");
  const error =
    rotar.isError && !(rotar.error instanceof TotpCancelled)
      ? t(ERRORES[problemCode(rotar.error) ?? ""] ?? "fleetOps.certs.err.generic")
      : null;
  const filas = [...(lista.data?.items ?? [])].sort((a, b) => a.days_left - b.days_left);

  return (
    <div className="grid gap-(--gap)">
      {rotacion ? (
        <RotationProgress rotation={rotacion} name={nombre(rotacion.node_id)} onClose={() => setRotacion(null)} />
      ) : null}
      <Module
        title={t("fleetOps.certs.title")}
        hint={t("fleetOps.certs.hint")}
        icon={KeyRound}
        action={
          <label className="flex shrink-0 items-center gap-1.5 text-sm text-fg-2">
            <span className="sr-only sm:not-sr-only">{t("fleetOps.certs.window")}</span>
            <select
              value={dias}
              onChange={(e) => setDias(Number(e.target.value))}
              className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
            >
              {PLAZOS.map(([v, k]) => (
                <option key={v} value={v}>
                  {t(k)}
                </option>
              ))}
            </select>
          </label>
        }
      >
        <Toast text={error} error collapse />
        {lista.status === "pending" ? (
          <Skeleton className="h-40" />
        ) : lista.status === "error" ? (
          <EmptyState
            icon={TriangleAlert}
            title={t("fleetOps.certs.errorTitle")}
            action={<Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
          />
        ) : filas.length === 0 ? (
          <EmptyState icon={KeyRound} title={t("fleetOps.certs.emptyTitle")} hint={t("fleetOps.certs.emptyHint")} />
        ) : (
          <Table
            containerProps={{ role: "region", "aria-label": t("fleetOps.certs.caption"), tabIndex: 0 }}
            aria-label={t("fleetOps.certs.caption")}
          >
            <TableHeader>
              <TableRow>
                <TableHead>{t("fleetOps.certs.node")}</TableHead>
                <TableHead>{t("fleetOps.certs.left")}</TableHead>
                <TableHead className="hidden sm:table-cell">{t("fleetOps.certs.expires")}</TableHead>
                <TableHead className="text-right">{t("fleetOps.certs.actions")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {filas.map((c) => (
                <TableRow key={c.certificate_id} data-testid="cert-row">
                  <TableCell className="font-medium">
                    {/* En angosto el nombre parte líneas para que las acciones no queden cortadas. */}
                    <span className="block whitespace-normal sm:whitespace-nowrap">{nombre(c.node_id)}</span>
                  </TableCell>
                  <TableCell>
                    <StatusPill tone={certTone(c.days_left)}>{leftText(c.days_left)}</StatusPill>
                  </TableCell>
                  <TableCell className="hidden text-fg-2 sm:table-cell">{formatDate(c.not_after)}</TableCell>
                  <TableCell className="text-right">
                    <span className="inline-flex gap-1">
                      <Button
                        variant="ghost"
                        size="icon"
                        aria-label={t("fleetOps.certs.historyName", { name: nombre(c.node_id) })}
                        onClick={() => setHistorial(c.node_id)}
                      >
                        <History size={14} aria-hidden="true" />
                      </Button>
                      <Button
                        variant="outline"
                        aria-label={t("fleetOps.certs.rotateName", { name: nombre(c.node_id) })}
                        disabled={rotar.isPending}
                        onClick={() => {
                          rotar.reset();
                          setPorRotar(c);
                        }}
                      >
                        <RefreshCw size={14} aria-hidden="true" />
                        <span className="hidden sm:inline">{t("fleetOps.certs.rotate")}</span>
                      </Button>
                    </span>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </Module>
      <Dialog
        open={Boolean(porRotar)}
        title={t("fleetOps.certs.confirmTitle")}
        description={t("fleetOps.certs.confirmBody", { name: porRotar ? nombre(porRotar.node_id) : "" })}
        onClose={() => setPorRotar(null)}
        footer={
          <>
            <Button type="button" variant="outline" onClick={() => setPorRotar(null)}>
              {t("fleetOps.certs.keep")}
            </Button>
            <Button
              type="button"
              onClick={() => {
                if (porRotar) rotar.mutate(porRotar.node_id);
                setPorRotar(null);
              }}
            >
              {t("fleetOps.certs.confirm")}
            </Button>
          </>
        }
      />
      {historial ? (
        <HistoryDialog nodeId={historial} name={nombre(historial)} onClose={() => setHistorial(null)} />
      ) : null}
      {dialog}
    </div>
  );
}
