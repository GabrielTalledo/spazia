// Vista «Detección» (/ops/detection; FE-66, FE-67, FE-69, FE-70, FE-103): nodo con cámara y cinco secciones —vista instantánea,
// zonas, parámetros, validación y calidad—. Zonas, parámetros y campañas son solo de administración (DLT-017). La sección y
// el nodo viven en la URL. Base: ModelsView y FleetView del MVP.
import { useQuery } from "@tanstack/react-query";
import { Camera, ScanEye, TriangleAlert } from "lucide-react";
import { useSearchParams } from "react-router";
import { useSpaces } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { cn } from "../../lib/cn";
import { registerMessages } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { listNodes } from "../devices/api";
import { dkeys } from "../devices/hooks";
import { nodeNames } from "../devices/model";
import { ParamsPanel } from "./ParamsPanel";
import { QualityPanel } from "./QualityPanel";
import { SnapshotViewer } from "./SnapshotViewer";
import { tx, type DKey } from "./text";
import { ValidationPanel } from "./ValidationPanel";
import { ZoneEditor } from "./ZoneEditor";

registerMessages(devicesMessages);

const TABS = [
  ["view", "detection.tabs.view", false],
  ["zones", "detection.tabs.zones", true],
  ["params", "detection.tabs.params", false],
  ["validation", "detection.tabs.validation", false],
  ["quality", "detection.tabs.quality", false],
] as const satisfies readonly (readonly [string, DKey, boolean])[];
type Tab = (typeof TABS)[number][0];

export default function DetectionView() {
  const [params, setParams] = useSearchParams();
  const { role } = useMe();
  const admin = role === "admin";
  const { espacios } = useSpaces();
  const nodos = useQuery({ queryKey: dkeys.nodes, queryFn: ({ signal }) => listNodes({ signal }), staleTime: 15_000 });
  const conCamara = (nodos.data ?? []).filter((n) => n.has_camera && n.space_id && n.status !== "retired");
  const nombres = nodeNames(nodos.data ?? [], espacios);
  const nodo = conCamara.find((n) => n.node_id === params.get("node")) ?? conCamara[0];
  const visibles = TABS.filter(([, , soloAdmin]) => admin || !soloAdmin);
  const pedida = params.get("tab");
  const tab: Tab = visibles.find(([k]) => k === pedida)?.[0] ?? "view";
  const fijar = (cambio: Record<string, string>) => {
    const siguiente = new URLSearchParams(params);
    for (const [k, v] of Object.entries(cambio)) siguiente.set(k, v);
    setParams(siguiente, { replace: true });
  };

  const titulo = (
    <div className="flex items-center gap-2">
      <ScanEye size={18} aria-hidden="true" className="text-accent" />
      <div>
        <h1 className="text-lg font-semibold text-fg">{tx("detection.title")}</h1>
        <p className="text-sm text-fg-2">{tx("detection.hint")}</p>
      </div>
    </div>
  );
  // La cabecera se muestra siempre; los estados de carga, error y vacío van debajo (FE-96, axe page-has-heading-one).
  if (nodos.isPending || nodos.isError || !nodo)
    return (
      <div className="flex flex-col gap-(--gap) pb-(--gap)">
        <header>{titulo}</header>
        {nodos.isPending ? (
          <section className="flex flex-col gap-(--gap)" role="status" aria-label={tx("detection.loadError")}>
            <Skeleton className="h-12" />
            <Skeleton className="h-96" />
          </section>
        ) : nodos.isError ? (
          <EmptyState
            icon={TriangleAlert}
            title={tx("detection.error.title")}
            action={
              <button
                type="button"
                className="text-sm font-medium text-accent underline"
                onClick={() => void nodos.refetch()}
              >
                {tx("detection.retry")}
              </button>
            }
          />
        ) : (
          <EmptyState icon={Camera} title={tx("detection.empty.title")} hint={tx("detection.empty.hint")} />
        )}
      </div>
    );

  const nombre = nombres.get(nodo.node_id) ?? "";
  const espacio = nodo.space_id as string;
  return (
    <div className="flex flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end justify-between gap-2">
        {titulo}
        <div className="flex flex-col gap-1">
          <label htmlFor="det-node" className="text-xs text-fg-2">
            {tx("detection.node")}
          </label>
          <select
            id="det-node"
            value={nodo.node_id}
            onChange={(e) => fijar({ node: e.target.value })}
            className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
          >
            {conCamara.map((n) => (
              <option key={n.node_id} value={n.node_id}>
                {tx(n.online ? "detection.nodeOnline" : "detection.nodeOffline", {
                  name: nombres.get(n.node_id) ?? "",
                })}
              </option>
            ))}
          </select>
        </div>
      </header>
      <div
        role="tablist"
        aria-label={tx("detection.tabs.label")}
        className="flex gap-1 overflow-x-auto border-b border-border"
      >
        {visibles.map(([k, clave]) => (
          <button
            key={k}
            type="button"
            role="tab"
            id={`det-tab-${k}`}
            aria-selected={tab === k}
            aria-controls="det-panel"
            tabIndex={tab === k ? 0 : -1}
            onClick={() => fijar({ tab: k })}
            onKeyDown={(e) => {
              const i = visibles.findIndex(([x]) => x === tab);
              const paso = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
              if (!paso) return;
              e.preventDefault();
              const destino = visibles[(i + paso + visibles.length) % visibles.length];
              if (!destino) return;
              fijar({ tab: destino[0] });
              requestAnimationFrame(() => document.getElementById(`det-tab-${destino[0]}`)?.focus());
            }}
            className={cn(
              "h-(--control-h) shrink-0 border-b-2 px-3 text-sm font-medium whitespace-nowrap transition-colors duration-(--dur-fast) motion-reduce:transition-none",
              tab === k ? "border-accent text-fg" : "border-transparent text-fg-2 hover:text-fg",
            )}
          >
            {tx(clave)}
          </button>
        ))}
      </div>
      <div id="det-panel" role="tabpanel" aria-labelledby={`det-tab-${tab}`} className="min-w-0">
        {tab === "view" ? <SnapshotViewer spaceId={espacio} nodeId={nodo.node_id} nodeName={nombre} /> : null}
        {tab === "zones" && admin ? (
          <ZoneEditor key={`${espacio}-${nodo.node_id}`} spaceId={espacio} nodeId={nodo.node_id} />
        ) : null}
        {tab === "params" ? <ParamsPanel nodeId={nodo.node_id} spaceId={espacio} admin={admin} /> : null}
        {tab === "validation" ? <ValidationPanel spaceId={espacio} nodeId={nodo.node_id} admin={admin} /> : null}
        {tab === "quality" ? <QualityPanel spaceId={espacio} nodeId={nodo.node_id} /> : null}
      </div>
    </div>
  );
}
