// Reasignación y baja de un nodo (FE-53): el nodo se mueve de espacio sin perder su historial; la baja revoca su certificado
// y pide confirmación. Toda escritura pasa por el segundo factor si venció su ventana (D-09).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowRightLeft, Trash2 } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { assignNode, retireNode, type DeviceNode } from "./fleetApi";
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
  const [confirmar, setConfirmar] = useState(false);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const nodo = vigentes.find((n) => n.node_id === nodoId);
  const igual = Boolean(nodo) && (nodo?.space_id ?? "") === destino;

  const guardar = useMutation({
    mutationFn: (accion: "assign" | "retire") =>
      run(() => (accion === "assign" ? assignNode(nodoId, destino || null) : retireNode(nodoId))),
    onSuccess: (_n, accion) => {
      setAviso({ texto: t(accion === "assign" ? "fleet.manage.reassigned" : "fleet.manage.retired"), error: false });
      if (accion === "retire") setNodoId("");
      setConfirmar(false);
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
    },
    onError: (e) => {
      setConfirmar(false);
      if (!(e instanceof TotpCancelled)) setAviso({ texto: t("fleet.manage.failed"), error: true });
    },
  });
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
          if (nodo && !igual) guardar.mutate("assign");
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
            {spaces.map((s) => (
              <option key={s.space_id} value={s.space_id}>
                {s.name}
              </option>
            ))}
          </select>
        </Field>
        <div className="flex flex-wrap items-center gap-2 sm:col-span-2">
          <Button type="submit" disabled={!nodo || igual || guardar.isPending}>
            <ArrowRightLeft size={14} aria-hidden="true" />
            {guardar.isPending ? t("fleet.manage.saving") : t("fleet.manage.reassign")}
          </Button>
          <Button
            type="button"
            variant="outline"
            disabled={!nodo || guardar.isPending}
            onClick={() => setConfirmar(true)}
          >
            <Trash2 size={14} aria-hidden="true" />
            {t("fleet.manage.retire")}
          </Button>
          <Toast text={aviso?.texto ?? null} error={aviso?.error} />
        </div>
      </form>
      <Dialog
        open={confirmar}
        title={t("fleet.manage.confirmTitle")}
        description={t("fleet.manage.confirmBody", { name: nodo ? (names.get(nodo.node_id) ?? "") : "" })}
        onClose={() => setConfirmar(false)}
        footer={
          <>
            <Button type="button" variant="outline" onClick={() => setConfirmar(false)}>
              {t("fleet.manage.keep")}
            </Button>
            <Button type="button" disabled={guardar.isPending} onClick={() => guardar.mutate("retire")}>
              {t("fleet.manage.confirm")}
            </Button>
          </>
        }
      />
    </Module>
  );
}
