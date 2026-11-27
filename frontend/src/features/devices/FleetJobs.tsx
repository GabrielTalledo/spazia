// Trabajos de flota (FE-57): actualización del programa de los nodos por etapas, con aborto automático si falla el 10 % del grupo.
// Lista las recientes con su avance y permite programar una nueva; la escritura pide el segundo factor (D-09).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Rocket } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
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
  const errVersion = VERSION_FORMAT.test(version.trim()) ? undefined : t("fleet.jobs.versionError");
  const errNodos = elegidos.length === 0 ? t("fleet.jobs.pickError") : undefined;
  const crear = useMutation({
    mutationFn: () =>
      run(() =>
        createDeployment(
          version.trim(),
          toStages(
            elegibles.filter((n) => elegidos.includes(n.node_id)).map((n) => n.node_id),
            tam,
          ),
        ),
      ),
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
      </div>
      <fieldset className="grid gap-1">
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
        {intentado && errNodos ? (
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
        <Toast text={aviso?.texto ?? null} error={aviso?.error} />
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
            return (
              <li key={d.agent_deployment_id} className="flex min-h-9 items-center gap-2 py-1">
                <span className="num min-w-0 flex-1 truncate text-sm font-medium text-fg">{d.version}</span>
                <span className="shrink-0 text-xs text-fg-3">
                  {d.stages.length === 1
                    ? t("fleet.jobs.stageOne", { nodes: total })
                    : t("fleet.jobs.stages", { n: d.stages.length, nodes: total })}
                </span>
                <Badge tone={estado.tone}>{t(estado.key)}</Badge>
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}
