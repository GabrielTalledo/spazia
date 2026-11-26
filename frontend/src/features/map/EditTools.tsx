// Herramientas de edición del mapa (FE-104, DLT-035, DLT-037): contorno con versión esperada y ubicación del nodo con tolerancia de 50 m.
// Base: el editor de polígono del MVP (feat/panel-moderno, features/mapa), con validación previa a la del servidor y mensajes por causa.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { formatNumber } from "../../routes/panel/lib/format";
import { WriteError, type Space } from "../spaces/api";
import { NativeSelect } from "../spaces/NativeSelect";
import { setBoundary, setNodeLocation, type SpaceNode } from "./api";
import { areaM2, distanceToPolygonM, NEAR_METERS, ringProblem, toGeojson, type LonLat } from "./geo";
import { mapKeys } from "./hooks";

export function ToolPanel({ title, help, children }: { title: string; help: string; children: ReactNode }) {
  return (
    <section
      aria-label={title}
      className="flex flex-col gap-2 rounded-inner border border-accent/40 bg-accent-soft/40 p-3 motion-fade"
    >
      <h3 className="text-sm font-semibold text-fg">{title}</h3>
      <p className="text-xs text-fg-2">{help}</p>
      {children}
    </section>
  );
}

export function Feedback({ ok, error, action }: { ok?: string | null; error?: string | null; action?: ReactNode }) {
  return (
    <div aria-live="polite" className="min-h-5 text-sm">
      {error ? (
        <p role="alert" className="flex flex-wrap items-center gap-2 text-critical-fg">
          {error}
          {action}
        </p>
      ) : ok ? (
        <p className="text-ok-fg">{ok}</p>
      ) : null}
    </div>
  );
}

const invalidarEspacio = (qc: ReturnType<typeof useQueryClient>, id: string) =>
  Promise.all([
    qc.invalidateQueries({ queryKey: ["catalog", "space", id] }),
    qc.invalidateQueries({ queryKey: ["catalog", "spaces"] }),
  ]);

interface BoundaryProps {
  space: Space;
  ring: LonLat[];
  onDone: () => void;
}

export function BoundaryTool({ space, ring, onDone }: BoundaryProps) {
  const qc = useQueryClient();
  const [error, setError] = useState<{ text: string; reload: boolean } | null>(null);
  const problema = ringProblem(ring);
  const guardar = useMutation({
    mutationFn: () => setBoundary(space.space_id, toGeojson(ring), space.boundary_version ?? 0),
    onSuccess: async () => {
      await invalidarEspacio(qc, space.space_id);
      onDone();
    },
    onError: (e) => {
      const s = e instanceof WriteError ? e.status : 0;
      setError({
        text: s === 409 ? t("map.edit.conflict") : s === 422 ? t("map.edit.rejected") : t("map.edit.failed"),
        reload: s === 409,
      });
    },
  });
  return (
    <ToolPanel title={t("map.edit.title")} help={t("map.edit.help")}>
      <p className="num text-sm text-fg">
        {t("map.edit.stats", { n: ring.length, area: formatNumber(areaM2(ring), 0) })}
      </p>
      {problema ? (
        <p role="alert" className="text-sm text-warn-fg">
          {t(`map.edit.problem.${problema}`)}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button disabled={Boolean(problema) || guardar.isPending} onClick={() => guardar.mutate()}>
          {t("map.edit.save")}
        </Button>
        <Button variant="outline" onClick={onDone}>
          {t("map.edit.discard")}
        </Button>
      </div>
      <Feedback
        error={error?.text}
        action={
          error?.reload ? (
            <Button
              variant="outline"
              onClick={() => {
                void invalidarEspacio(qc, space.space_id).then(onDone);
              }}
            >
              {t("map.edit.reload")}
            </Button>
          ) : null
        }
      />
    </ToolPanel>
  );
}

export const nodeName = (n: SpaceNode, i: number) => n.display_name || t("map.node.unnamed", { n: i + 1 });

interface NodeProps {
  space: Space;
  ring: LonLat[];
  nodes: SpaceNode[];
  nodeId: string;
  onNode: (id: string) => void;
  pos: LonLat | null;
  onDone: () => void;
}

export function NodeTool({ space, ring, nodes, nodeId, onNode, pos, onDone }: NodeProps) {
  const qc = useQueryClient();
  const [estado, setEstado] = useState<{ ok?: string; error?: string }>({});
  const distancia = pos ? distanceToPolygonM(pos, ring) : 0;
  const lejos = distancia > NEAR_METERS;
  const guardar = useMutation({
    mutationFn: () => setNodeLocation(space.space_id, nodeId, (pos as LonLat)[1], (pos as LonLat)[0]),
    onSuccess: async () => {
      setEstado({ ok: t("map.node.saved") });
      await qc.invalidateQueries({ queryKey: mapKeys.nodes(space.space_id) });
    },
    onError: (e) => {
      const s = e instanceof WriteError ? e.status : 0;
      setEstado({
        error:
          s === 422
            ? t("map.node.rejected")
            : s === 404 || s === 409
              ? t("map.node.notAssigned")
              : t("map.edit.failed"),
      });
    },
  });
  if (nodes.length === 0) {
    return (
      <ToolPanel title={t("map.node.title")} help={t("map.node.none")}>
        <Button variant="outline" onClick={onDone}>
          {t("spaces.form.close")}
        </Button>
      </ToolPanel>
    );
  }
  return (
    <ToolPanel title={t("map.node.title")} help={t("map.node.help")}>
      <label className="flex flex-col gap-1 text-sm text-fg-2">
        {t("map.node.choose")}
        <NativeSelect value={nodeId} onChange={(e) => onNode(e.target.value)}>
          {nodes.map((n, i) => (
            <option key={n.node_id} value={n.node_id}>
              {`${nodeName(n, i)} · ${t(n.online ? "map.node.online" : "map.node.offline")}`}
            </option>
          ))}
        </NativeSelect>
      </label>
      <p className={lejos ? "text-sm text-warn-fg" : "text-sm text-fg-2"} role={lejos ? "alert" : undefined}>
        {lejos
          ? t("map.node.far", { m: formatNumber(distancia, 0), max: NEAR_METERS })
          : distancia === 0
            ? t("map.node.inside")
            : t("map.node.near", { m: formatNumber(distancia, 0) })}
      </p>
      <div className="flex flex-wrap gap-2">
        <Button disabled={!pos || lejos || guardar.isPending} onClick={() => guardar.mutate()}>
          {t("map.node.save")}
        </Button>
        <Button variant="outline" onClick={onDone}>
          {t("spaces.form.close")}
        </Button>
      </div>
      <Feedback ok={estado.ok} error={estado.error} />
    </ToolPanel>
  );
}
