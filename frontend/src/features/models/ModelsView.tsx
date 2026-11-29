// Vista «Modelos» (/admin/models, FE-64, FE-65; solo administrador): versiones, despliegues y ficha técnica a la izquierda;
// aprobación de la versión o avance del despliegue a la derecha. La selección vive en la URL. Base: FleetView y la cadena de datos del MVP.
import { useQuery } from "@tanstack/react-query";
import { Boxes, Plus, TriangleAlert } from "lucide-react";
import { lazy, Suspense, useRef, useState } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { modelsMessages } from "../../i18n/es/models";
import { listNodes } from "../devices/api";
import { dkeys } from "../devices/hooks";
import { nodeNames } from "../devices/model";
import { useSpaces } from "../../app/useSpaces";
import { useTotpGuard } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import type { ModelDeployment, ModelVersion } from "./api";
import { ArtifactSteps } from "./ArtifactSteps";
import { DeployPanel } from "./DeployPanel";
import { useDeployments, useVersions } from "./hooks";
import { Metrics } from "./Metrics";
import { groupRollouts, isRunning, sortVersions, versionName } from "./model";
import { RegisterDialog, type PendingUpload } from "./RegisterDialog";
import { RolloutHistory } from "./RolloutHistory";
import { RolloutPanel } from "./RolloutPanel";
import { TechSheet } from "./TechSheet";
import { VersionsTable } from "./VersionsTable";
import { VersionSummary } from "./VersionSummary";

const Comparison = lazy(() => import("./Comparison"));

registerMessages(devicesMessages);
registerMessages(modelsMessages);

function Summary({ versions, history }: { versions: ModelVersion[]; history: ModelDeployment[] }) {
  const cuenta = (estado: ModelVersion["status"]) => versions.filter((v) => v.status === estado).length;
  const celdas: [Key, number][] = [
    ["models.sum.inUse", versions.reduce((n, v) => n + (v.active_nodes ?? 0), 0)],
    ["models.sum.pending", cuenta("candidate")],
    ["models.sum.approved", cuenta("approved")],
    ["models.sum.running", groupRollouts(history.filter(isRunning)).length],
  ];
  return (
    <ul aria-label={t("models.sum.label")} className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
      {celdas.map(([clave, valor]) => (
        <li
          key={clave}
          className="flex items-baseline justify-between gap-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5"
        >
          <span className="text-sm text-fg-2">{t(clave)}</span>
          <span key={valor} className="datum-flash num text-base font-semibold text-fg">
            {valor}
          </span>
        </li>
      ))}
    </ul>
  );
}

function Loading() {
  return (
    <section className="flex flex-col gap-(--gap) pb-(--gap)" role="status" aria-label={t("state.loading")}>
      <Skeleton className="h-12" />
      <Skeleton className="h-9" />
      <div className="grid gap-(--gap) xl:grid-cols-2">
        <Skeleton className="h-64" />
        <Skeleton className="h-96" />
      </div>
    </section>
  );
}

export default function ModelsView() {
  const [params, setParams] = useSearchParams();
  const consulta = useVersions();
  const despliegues = useDeployments();
  const { espacios } = useSpaces();
  const nodos = useQuery({ queryKey: dkeys.nodes, queryFn: ({ signal }) => listNodes({ signal }), staleTime: 15_000 });
  const { run, dialog } = useTotpGuard();
  const [registrando, setRegistrando] = useState(false);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const [pendientes, setPendientes] = useState<Record<string, PendingUpload>>({});
  const detalle = useRef<HTMLDivElement>(null);

  const versiones = sortVersions(consulta.data ?? []);
  const historial = despliegues.data?.pages.flatMap((p) => p.items) ?? [];
  const nombres = nodeNames(nodos.data ?? [], espacios);
  const nodeName = (id: string) => nombres.get(id) ?? t("models.nodeGone");
  const versionLabel = (id: string) => {
    const v = versiones.find((x) => x.model_version_id === id);
    return v ? versionName(v) : t("models.versionGone");
  };
  const rolloutId = params.get("rollout");
  const elegida = versiones.find((v) => v.model_version_id === params.get("version")) ?? versiones[0];

  const abrir = (clave: "version" | "rollout", id: string | null) => {
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (clave === "version") n.delete("rollout");
        if (id) n.set(clave, id);
        else n.delete(clave);
        return n;
      },
      { replace: true },
    );
    // En una sola columna la ficha queda debajo de las listas: se lleva a la vista.
    if (id && !window.matchMedia("(min-width: 80rem)").matches)
      requestAnimationFrame(() => detalle.current?.scrollIntoView({ block: "start" }));
  };

  const olvidar = (id: string) => setPendientes((p) => Object.fromEntries(Object.entries(p).filter(([k]) => k !== id)));

  const registrada = (id: string, pendiente: PendingUpload | null, ok: boolean) => {
    setRegistrando(false);
    if (pendiente) setPendientes((p) => ({ ...p, [id]: pendiente }));
    setAviso({ text: t(ok ? "models.reg.done" : "models.reg.partial"), error: !ok });
    abrir("version", id);
  };

  if (consulta.status === "pending") return <Loading />;

  const ficha = () => {
    if (rolloutId)
      return (
        <RolloutPanel
          key={rolloutId}
          rolloutId={rolloutId}
          versionLabel={versionLabel}
          nodeName={nodeName}
          onClose={() => abrir("rollout", null)}
        />
      );
    if (!elegida) return <EmptyState icon={Boxes} title={t("models.detail.pick")} hint={t("models.detail.pickHint")} />;
    const id = elegida.model_version_id ?? "";
    return (
      <div
        key={id}
        role="group"
        aria-label={t("models.detail.label", { name: versionName(elegida) })}
        className="grid min-w-0 gap-(--gap)"
      >
        <VersionSummary version={elegida} run={run} />
        {elegida.status === "candidate" ? (
          <ArtifactSteps version={elegida} pending={pendientes[id]} onUploaded={() => olvidar(id)} />
        ) : null}
        <Metrics version={elegida} />
        {elegida.status !== "candidate" || (elegida.active_nodes ?? 0) > 0 ? (
          <DeployPanel
            version={elegida}
            versions={versiones}
            history={historial}
            nodes={nodos.data ?? []}
            nodeName={nodeName}
            run={run}
            onStarted={(r) => abrir("rollout", r)}
          />
        ) : null}
      </div>
    );
  };

  return (
    <section className="flex flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("models.title")}</h1>
          <p className="text-sm text-fg-2">{t("models.hint")}</p>
        </div>
        <Button onClick={() => setRegistrando(true)}>
          <Plus size={14} aria-hidden="true" />
          {t("models.register")}
        </Button>
      </header>
      {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
      {consulta.status === "error" ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("models.error.title")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
        />
      ) : versiones.length === 0 ? (
        <EmptyState icon={Boxes} title={t("models.empty.title")} hint={t("models.empty.hint")} />
      ) : (
        <>
          <Summary versions={versiones} history={historial} />
          <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)] xl:grid-rows-[auto_1fr]">
            <div className="grid min-w-0 content-start gap-(--gap)">
              <Module title={t("models.versions.title")} hint={t("models.versions.hint")} icon={Boxes}>
                <VersionsTable
                  versions={versiones}
                  selected={rolloutId ? null : (elegida?.model_version_id ?? null)}
                  onSelect={(id) => abrir("version", id)}
                />
              </Module>
              <RolloutHistory
                query={despliegues}
                selected={rolloutId}
                versionLabel={versionLabel}
                onSelect={(id) => abrir("rollout", id)}
              />
            </div>
            <div ref={detalle} className="min-w-0 scroll-mt-14 xl:col-start-2 xl:row-span-2 xl:row-start-1">
              {ficha()}
            </div>
            {!rolloutId && elegida ? (
              <div className="min-w-0 xl:col-start-1">
                <TechSheet key={elegida.model_version_id} version={elegida} />
              </div>
            ) : null}
          </div>
          <Suspense fallback={<Skeleton className="h-40" />}>
            <Comparison />
          </Suspense>
        </>
      )}
      <RegisterDialog open={registrando} onClose={() => setRegistrando(false)} onRegistered={registrada} />
      {dialog}
    </section>
  );
}
