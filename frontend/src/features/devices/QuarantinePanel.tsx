// Corte y reactivación de la conexión del nodo (INV-15, solo administrador): confirmación explícita y código TOTP si el servidor lo pide.
import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { WriteError, quarantineNode, releaseQuarantine, verifyTotp, type DeviceNode } from "./api";
import { dkeys } from "./hooks";

type Paso = "reposo" | "confirmar" | "totp";

export function QuarantinePanel({ node }: { node: DeviceNode }) {
  const cliente = useQueryClient();
  const [paso, setPaso] = useState<Paso>("reposo");
  const [codigo, setCodigo] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [hecho, setHecho] = useState(false);
  const [ocupado, setOcupado] = useState(false);
  const cortada = Boolean(node.quarantine_state);
  const accion = cortada ? releaseQuarantine : quarantineNode;
  const estado = node.quarantine_state
    ? node.quarantine_state === "cut"
      ? t("devices.quarantine.stateCut")
      : t("devices.quarantine.stateQuarantined")
    : t("devices.quarantine.stateOk");

  async function ejecutar(conCodigo: boolean) {
    setOcupado(true);
    setError(null);
    try {
      if (conCodigo) await verifyTotp(codigo.trim());
      const nuevo = await accion(node.node_id);
      cliente.setQueryData(dkeys.node(node.node_id), nuevo);
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
      setPaso("reposo");
      setCodigo("");
      setHecho(true);
    } catch (e) {
      if (e instanceof WriteError && e.status === 403 && !conCodigo) setPaso("totp");
      else if (e instanceof WriteError && conCodigo && (e.status === 400 || e.status === 403 || e.status === 401))
        setError(t("devices.quarantine.totpWrong"));
      else setError(t("devices.quarantine.error"));
    } finally {
      setOcupado(false);
    }
  }

  return (
    <section
      className="flex flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)"
      aria-labelledby="q-title"
    >
      <h3 id="q-title" className="text-base font-semibold text-fg">
        {t("devices.quarantine.title")}
      </h3>
      <p className="text-sm text-fg-2">{estado}</p>
      {paso === "reposo" ? (
        <Button
          variant="outline"
          className="self-start"
          onClick={() => {
            setHecho(false);
            setPaso("confirmar");
          }}
        >
          {t(cortada ? "devices.quarantine.release" : "devices.quarantine.cut")}
        </Button>
      ) : null}
      {paso === "confirmar" ? (
        <div
          role="alertdialog"
          aria-labelledby="q-confirm"
          className="flex flex-col gap-2 rounded-control bg-warn-bg p-2"
        >
          <p id="q-confirm" className="text-sm font-medium text-warn-fg">
            {t(cortada ? "devices.quarantine.confirmReleaseTitle" : "devices.quarantine.confirmCutTitle")}
          </p>
          <p className="text-sm text-fg-2">
            {t(cortada ? "devices.quarantine.confirmReleaseBody" : "devices.quarantine.confirmCutBody")}
          </p>
          <div className="flex gap-2">
            <Button disabled={ocupado} onClick={() => void ejecutar(false)}>
              {t("devices.quarantine.confirm")}
            </Button>
            <Button variant="ghost" onClick={() => setPaso("reposo")}>
              {t("devices.quarantine.cancel")}
            </Button>
          </div>
        </div>
      ) : null}
      {paso === "totp" ? (
        <form
          className="flex flex-col gap-2 rounded-control bg-sunken p-2"
          onSubmit={(e) => {
            e.preventDefault();
            void ejecutar(true);
          }}
        >
          <p className="text-sm font-medium text-fg">{t("devices.quarantine.totpTitle")}</p>
          <label className="flex flex-col gap-1 text-sm text-fg-2">
            {t("devices.quarantine.totpBody")}
            <input
              autoFocus
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              aria-label={t("devices.quarantine.totpLabel")}
              value={codigo}
              onChange={(e) => setCodigo(e.target.value.replace(/\D/g, ""))}
              aria-invalid={error ? "true" : undefined}
              className="num h-(--control-h) w-32 rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
            />
          </label>
          <div className="flex gap-2">
            <Button type="submit" disabled={ocupado || codigo.length !== 6}>
              {t("devices.quarantine.confirm")}
            </Button>
            <Button type="button" variant="ghost" onClick={() => setPaso("reposo")}>
              {t("devices.quarantine.cancel")}
            </Button>
          </div>
        </form>
      ) : null}
      {error ? (
        <p role="alert" className="text-sm text-critical-fg">
          {error}
        </p>
      ) : null}
      {hecho ? (
        <p role="status" className="text-sm text-ok-fg">
          {t("devices.quarantine.done")}
        </p>
      ) : null}
    </section>
  );
}
