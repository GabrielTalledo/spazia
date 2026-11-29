// Trabajos de flota (FE-57): actualización del programa de los nodos por etapas, con aborto automático si falla el 10 % del grupo.
// Lista las recientes con su avance y permite programar una nueva; la escritura pide el segundo factor (D-09).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, Plus, Rocket } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { DeploymentDetail } from "./DeploymentDetail";
import { createDeployment, listDeployments, type DeviceNode } from "./fleetApi";
import { DEPLOY_STATE, inFleet, toStages, VERSION_FORMAT } from "./fleetModel";

const CAMPO = "h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg";
const KEY = ["devices", "deployments"] as const;
type Guardia = <T>(accion: () => Promise<T>) => Promise<T>;

function NewJob({
  nodes,
  names,
  run,
  onDone,
}: {
  nodes: DeviceNode[];
  names: Map<string, string>;
  run: Guardia;
  onDone: (texto: string, error: boolean) => void;
}) {
  const cliente = useQueryClient();
  const elegibles = inFleet(nodes).filter((n) => n.status === "active" && !n.quarantine_state);
  const [version, setVersion] = useState("");
  const [tam, setTam] = useState(2);
  const [elegidos, setElegidos] = useState<string[]>([]);
  const [intentado, setIntentado] = useState(false);
  const [piloto, setPiloto] = useState(false);
  const [promocion, setPromocion] = useState<"auto" | "manual">("auto");
  const sinGrupo = elegibles.some((n) => n.fleet_group === "canary") ? undefined : t("fleetOps.deploy.noPilot");
  const errVersion = VERSION_FORMAT.test(version.trim()) ? undefined : t("fleet.jobs.versionError");
  const sinElegir = elegidos.length === 0 ? t("fleet.jobs.pickError") : undefined;
  const errNodos = piloto ? sinGrupo : sinElegir;
  const crear = useMutation({
    mutationFn: () => {
      const marcados = elegibles.filter((n) => elegidos.includes(n.node_id)).map((n) => n.node_id);
      return run(() => createDeployment(version.trim(), piloto ? undefined : toStages(marcados, tam), promocion));
    },
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: KEY });
      onDone(t("fleet.jobs.started"), false);
    },
    onError: (e) => {
      if (e instanceof TotpCancelled) return;
      onDone(t("fleet.jobs.failed"), true);
    },
  });
  const alternar = (id: string) => setElegidos((l) => (l.includes(id) ? l.filter((x) => x !== id) : [...l, id]));

  return (
    <form
      className="grid gap-3 rounded-control border border-border bg-sunken p-(--pad-card)"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        setIntentado(true);
        if (!errVersion && !errNodos) crear.mutate();
      }}
    >
      <div className="grid gap-2 sm:grid-cols-2">
        <Field
          id="job-version"
          label={t("fleet.jobs.version")}
          hint={t("fleet.jobs.versionHint")}
          error={intentado ? errVersion : undefined}
        >
          <input
            id="job-version"
            value={version}
            onChange={(e) => setVersion(e.target.value)}
            inputMode="decimal"
            aria-invalid={intentado && Boolean(errVersion)}
            aria-describedby={`job-version-hint${intentado && errVersion ? " job-version-err" : ""}`}
            className={CAMPO}
          />
        </Field>
        <Field id="job-plan" label={t("fleetOps.deploy.plan")}>
          <select
            id="job-plan"
            value={piloto ? "pilot" : "pick"}
            onChange={(e) => setPiloto(e.target.value === "pilot")}
            className={CAMPO}
          >
            <option value="pick">{t("fleetOps.deploy.plan.pick")}</option>
            <option value="pilot">{t("fleetOps.deploy.plan.pilot")}</option>
          </select>
        </Field>
        {piloto ? null : (
          <Field id="job-size" label={t("fleet.jobs.size")} hint={t("fleet.jobs.sizeHint")}>
            <input
              id="job-size"
              type="number"
              min={1}
              max={Math.max(1, elegibles.length)}
              value={tam}
              onChange={(e) => setTam(Number(e.target.value) || 1)}
              aria-describedby="job-size-hint"
              className={CAMPO}
            />
          </Field>
        )}
        <Field id="job-promotion" label={t("fleetOps.deploy.promotion")}>
          <select
            id="job-promotion"
            value={promocion}
            onChange={(e) => setPromocion(e.target.value as "auto" | "manual")}
            className={CAMPO}
          >
            <option value="auto">{t("fleetOps.deploy.promotion.auto")}</option>
            <option value="manual">{t("fleetOps.deploy.promotion.manual")}</option>
          </select>
        </Field>
      </div>
      {piloto && intentado && errNodos ? (
        <p role="alert" className="text-xs text-critical-fg">
          {errNodos}
        </p>
      ) : null}
      <fieldset className="grid gap-1" hidden={piloto}>
        <legend className="text-sm font-medium text-fg">{t("fleet.jobs.pick")}</legend>
        <ul className="grid gap-1 sm:grid-cols-2">
          {elegibles.map((n) => (
            <li key={n.node_id}>
              <label className="flex min-h-7 items-center gap-2 text-sm text-fg">
                <input
                  type="checkbox"
                  checked={elegidos.includes(n.node_id)}
                  onChange={() => alternar(n.node_id)}
                  className="size-4 accent-(--accent)"
                />
                <span className="truncate">{names.get(n.node_id)}</span>
              </label>
            </li>
          ))}
        </ul>
        {!piloto && intentado && errNodos ? (
          <p role="alert" className="text-xs text-critical-fg">
            {errNodos}
          </p>
        ) : null}
      </fieldset>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={crear.isPending}>
          <Rocket size={14} aria-hidden="true" />
          {crear.isPending ? t("fleet.jobs.starting") : t("fleet.jobs.start")}
        </Button>
        <Button type="button" variant="outline" onClick={() => onDone("", false)}>
          {t("fleet.jobs.cancel")}
        </Button>
      </div>
    </form>
  );
}

export function FleetJobs({ nodes, names, run }: { nodes: DeviceNode[]; names: Map<string, string>; run: Guardia }) {
  const lista = useQuery({
    queryKey: KEY,
    queryFn: ({ signal }) => listDeployments({ signal }),
    staleTime: 15_000,
    refetchInterval: 30_000,
  });
  const [abierto, setAbierto] = useState(false);
  const [aviso, setAviso] = useState<{ texto: string; error: boolean } | null>(null);
  const [detalle, setDetalle] = useState<string | null>(null);
  const cerrar = (texto: string, error: boolean) => {
    setAbierto(false);
    setAviso(texto ? { texto, error } : null);
  };
  return (
    <Module
      title={t("fleet.jobs.title")}
      hint={t("fleet.jobs.hint")}
      icon={Rocket}
      action={
        abierto ? undefined : (
          <Button variant="outline" onClick={() => setAbierto(true)}>
            <Plus size={14} aria-hidden="true" />
            {t("fleet.jobs.new")}
          </Button>
        )
      }
    >
      {abierto ? (
        <NewJob nodes={nodes} names={names} run={run} onDone={cerrar} />
      ) : (
        <Toast text={aviso?.texto ?? null} error={aviso?.error} collapse />
      )}
      {lista.status === "pending" ? (
        <Skeleton className="h-20" />
      ) : lista.status === "error" ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("fleet.jobs.error")}
        </p>
      ) : lista.data.items.length === 0 ? (
        <EmptyState icon={Rocket} title={t("fleet.jobs.none")} hint={t("fleet.jobs.noneHint")} />
      ) : (
        <ul aria-label={t("fleet.jobs.list")} className="divide-y divide-border">
          {lista.data.items.map((d) => {
            const estado = DEPLOY_STATE[d.state];
            const total = d.stages.reduce((n, e) => n + e.node_ids.length, 0);
            const visible = detalle === d.agent_deployment_id;
            return (
              <li key={d.agent_deployment_id} className="grid gap-1 py-1">
                <button
                  type="button"
                  aria-expanded={visible}
                  aria-label={t(visible ? "fleetOps.deploy.close" : "fleetOps.deploy.open", { version: d.version })}
                  onClick={() => setDetalle(visible ? null : d.agent_deployment_id)}
                  className="flex min-h-9 w-full items-center gap-2 rounded-control px-1 text-left transition-colors duration-(--dur-fast) hover:bg-hover"
                >
                  <span className="num min-w-0 flex-1 truncate text-sm font-medium text-fg">{d.version}</span>
                  <span className="shrink-0 text-xs text-fg-2">
                    {d.stages.length === 1
                      ? t("fleet.jobs.stageOne", { nodes: total })
                      : t("fleet.jobs.stages", { n: d.stages.length, nodes: total })}
                  </span>
                  <Badge tone={estado.tone}>{t(estado.key)}</Badge>
                  <ChevronDown
                    size={14}
                    aria-hidden="true"
                    className={cn(
                      "shrink-0 text-fg-3 transition-transform duration-(--dur-fast)",
                      visible && "rotate-180",
                    )}
                  />
                </button>
                {visible ? <DeploymentDetail deployment={d} names={names} run={run} /> : null}
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}
