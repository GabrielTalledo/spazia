// Reasignación y baja de un nodo (FE-53, R1 y R3): se mueve de espacio sin perder su historial; la baja revoca su
// certificado y pide motivo. Ambas piden confirmación. También fija su grupo de actualización (R8). Toda escritura pasa
// por el segundo factor si venció su ventana (D-09).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowRightLeft, Trash2 } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { problemCode } from "../identity/http";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { assignNode, decommissionNode, setFleetGroup, type DeviceNode, type FleetGroup } from "./fleetApi";
import { dkeys } from "./hooks";
import { inFleet } from "./fleetModel";

const CAMPO = "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg";
type Guardia = <T>(accion: () => Promise<T>) => Promise<T>;

interface Props {
  nodes: DeviceNode[];
  names: Map<string, string>;
  spaces: SpaceSummary[];
  run: Guardia;
}

export function FleetManage({ nodes, names, spaces, run }: Props) {
  const cliente = useQueryClient();
  const vigentes = inFleet(nodes);
  const [nodoId, setNodoId] = useState("");
  const [destino, setDestino] = useState("");
  const [confirmar, setConfirmar] = useState<"assign" | "retire" | null>(null);
  const [motivo, setMotivo] = useState("");
  const [sinMotivo, setSinMotivo] = useState(false);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const nodo = vigentes.find((n) => n.node_id === nodoId);
  const igual = Boolean(nodo) && (nodo?.space_id ?? "") === destino;

  const guardar = useMutation({
    mutationFn: (accion: "assign" | "retire") =>
      run(() => (accion === "assign" ? assignNode(nodoId, destino || null) : decommissionNode(nodoId, motivo.trim()))),
    onSuccess: (_n, accion) => {
      setAviso({ texto: t(accion === "assign" ? "fleet.manage.reassigned" : "fleet.manage.retired"), error: false });
      if (accion === "retire") setNodoId("");
      setConfirmar(null);
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
    },
    onError: (e) => {
      setConfirmar(null);
      if (e instanceof TotpCancelled) return;
      const clave = problemCode(e) === "node_retired" ? "fleetOps.retire.already" : "fleet.manage.failed";
      setAviso({ texto: t(clave), error: true });
    },
  });
  const agrupar = useMutation({
    mutationFn: (grupo: FleetGroup) => run(() => setFleetGroup(nodoId, grupo)),
    onSuccess: () => {
      setAviso({ texto: t("fleetOps.group.saved"), error: false });
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
    },
    onError: (e) => {
      if (!(e instanceof TotpCancelled)) setAviso({ texto: t("fleet.manage.failed"), error: true });
    },
  });
  const pedirBaja = () => {
    setMotivo("");
    setSinMotivo(false);
    setConfirmar("retire");
  };
  const nombre = nodo ? (names.get(nodo.node_id) ?? "") : "";
  const espacio = spaces.find((s) => s.space_id === destino)?.name;
  const darDeBaja = () => (motivo.trim() ? guardar.mutate("retire") : setSinMotivo(true));
  const faltaMotivo = sinMotivo && !motivo.trim();
  const elegir = (id: string) => {
    setNodoId(id);
    setDestino(vigentes.find((n) => n.node_id === id)?.space_id ?? "");
    setAviso(null);
  };

  return (
    <Module title={t("fleet.manage.title")} hint={t("fleet.manage.hint")} icon={ArrowRightLeft}>
      <form
        className="grid gap-2 sm:grid-cols-2"
        onSubmit={(e) => {
          e.preventDefault();
          if (nodo && !igual) setConfirmar("assign");
        }}
      >
        <Field id="fleet-node" label={t("fleet.manage.node")}>
          <select id="fleet-node" value={nodoId} onChange={(e) => elegir(e.target.value)} className={CAMPO}>
            <option value="">{t("fleet.manage.pickNode")}</option>
            {vigentes.map((n) => (
              <option key={n.node_id} value={n.node_id}>
                {names.get(n.node_id)}
              </option>
            ))}
          </select>
        </Field>
        <Field id="fleet-space" label={t("fleet.manage.space")} error={igual ? t("fleet.manage.sameSpace") : undefined}>
          <select
            id="fleet-space"
            value={destino}
            disabled={!nodo}
            onChange={(e) => setDestino(e.target.value)}
            aria-describedby={igual ? "fleet-space-err" : undefined}
            className={CAMPO}
          >
            <option value="">{t("fleet.manage.noSpace")}</option>
            {/* Un espacio archivado no se elige como destino; solo se nombra si el nodo sigue en él. */}
            {spaces
              .filter((s) => s.status !== "archived" || s.space_id === nodo?.space_id)
              .map((s) => (
                <option key={s.space_id} value={s.space_id}>
                  {s.name}
                </option>
              ))}
          </select>
        </Field>
        <div className="sm:col-span-2">
          <Field id="fleet-group" label={t("fleetOps.group.label")} hint={t("fleetOps.group.hint")}>
            <select
              id="fleet-group"
              value={nodo?.fleet_group ?? "general"}
              disabled={!nodo || agrupar.isPending}
              onChange={(e) => agrupar.mutate(e.target.value as FleetGroup)}
              aria-describedby="fleet-group-hint"
              className={CAMPO}
            >
              <option value="general">{t("fleetOps.group.general")}</option>
              <option value="canary">{t("fleetOps.group.canary")}</option>
            </select>
          </Field>
        </div>
        <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
          <Button type="submit" disabled={!nodo || igual || guardar.isPending}>
            <ArrowRightLeft size={14} aria-hidden="true" />
            {t("fleet.manage.reassign")}
          </Button>
          <Button type="button" variant="outline" disabled={!nodo || guardar.isPending} onClick={pedirBaja}>
            <Trash2 size={14} aria-hidden="true" />
            {t("fleet.manage.retire")}
          </Button>
          <Toast text={aviso?.texto ?? null} error={aviso?.error} />
        </div>
      </form>
      <Dialog
        open={confirmar === "assign"}
        title={t("fleetOps.reassign.title")}
        description={
          espacio
            ? t("fleetOps.reassign.body", { name: nombre, space: espacio })
            : t("fleetOps.reassign.bodyNone", { name: nombre })
        }
        onClose={() => setConfirmar(null)}
        footer={
          <>
            <Button type="button" variant="outline" onClick={() => setConfirmar(null)}>
              {t("fleetOps.reassign.keep")}
            </Button>
            <Button type="button" disabled={guardar.isPending} onClick={() => guardar.mutate("assign")}>
              {guardar.isPending ? t("fleet.manage.saving") : t("fleetOps.reassign.confirm")}
            </Button>
          </>
        }
      />
      <Dialog
        open={confirmar === "retire"}
        title={t("fleet.manage.confirmTitle")}
        description={t("fleet.manage.confirmBody", { name: nombre })}
        onClose={() => setConfirmar(null)}
        footer={
          <>
            <Button type="button" variant="outline" onClick={() => setConfirmar(null)}>
              {t("fleet.manage.keep")}
            </Button>
            <Button type="button" disabled={guardar.isPending} onClick={darDeBaja}>
              {t("fleet.manage.confirm")}
            </Button>
          </>
        }
      >
        <Field
          id="retire-reason"
          label={t("fleetOps.retire.reason")}
          hint={t("fleetOps.retire.reasonHint")}
          error={faltaMotivo ? t("fleetOps.retire.reasonError") : undefined}
        >
          <Textarea
            id="retire-reason"
            maxLength={300}
            rows={2}
            value={motivo}
            onChange={(e) => setMotivo(e.target.value)}
            aria-invalid={faltaMotivo}
            aria-describedby={faltaMotivo ? "retire-reason-hint retire-reason-err" : "retire-reason-hint"}
          />
        </Field>
      </Dialog>
    </Module>
  );
}
