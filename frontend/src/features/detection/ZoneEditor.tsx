// Editor versionado de zonas (FE-66, DLT-017: solo administración; SPEC-024 R1, R7, R9). La imagen de configuración llega
// por el mismo canal efímero de la vista instantánea y se descarta al salir; cada publicación crea una versión nueva.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Camera, Eraser, History, Plus, Shapes, Trash2, Upload } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { cn } from "../../lib/cn";
import { Module, Toast } from "../notifications/parts";
import { captureSnapshot, createZoneVersion, DetectionError, listZoneVersions, type ZoneSet } from "./api";
import { canAddZone, PROBLEM_KEY, snapshotError, zoneProblems, type ZoneDraft } from "./model";
import { rescale, toPx, type Px } from "./polygon";
import { tx } from "./text";
import { useEphemeralImage } from "./useEphemeralImage";
import { ZoneCanvas } from "./ZoneCanvas";

const BASE_W = 320;
const BASE_H = 240;
let secuencia = 0;
const nuevaClave = () => `z${++secuencia}`;
const fecha = (iso: string) =>
  new Date(iso).toLocaleString("es-PE", { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" });

const desdeVersion = (v: ZoneSet | undefined): ZoneDraft[] =>
  v?.zones.length
    ? v.zones.map((z) => ({ key: nuevaClave(), name: z.name, active: z.active, points: z.polygon_px.map(toPx) }))
    : [{ key: nuevaClave(), name: "zona-1", active: true, points: [] }];

function Versions({ items }: { items: ZoneSet[] }) {
  return (
    <section aria-labelledby="zone-versions" className="flex flex-col gap-1.5">
      <h3 id="zone-versions" className="flex items-center gap-1.5 text-sm font-medium text-fg">
        <History size={14} aria-hidden="true" className="text-fg-2" />
        {tx("detection.zones.versions")}
      </h3>
      {items.length === 0 ? (
        <p className="text-sm text-fg-2">{tx("detection.zones.noVersions")}</p>
      ) : (
        <ol className="divide-y divide-border rounded-control border border-border">
          {items.slice(0, 6).map((v, i) => {
            const autor = v.zones[0]?.created_by_name;
            const meta = { count: v.zones.length, date: fecha(v.created_at) };
            return (
              <li key={v.version} className="flex h-9 items-center justify-between gap-2 px-2 text-sm">
                <span className="font-medium text-fg">{tx("detection.zones.version", { n: v.version })}</span>
                <span className="num truncate text-xs text-fg-2">
                  {autor
                    ? tx("detection.zones.versionBy", { ...meta, name: autor })
                    : tx("detection.zones.versionMeta", meta)}
                </span>
                {i === 0 ? <Badge tone="ok">{tx("detection.params.synced")}</Badge> : null}
              </li>
            );
          })}
        </ol>
      )}
    </section>
  );
}

export function ZoneEditor({ spaceId, nodeId }: { spaceId: string; nodeId: string }) {
  const cliente = useQueryClient();
  const versiones = useQuery({
    queryKey: ["detection", "zones", spaceId],
    queryFn: ({ signal }) => listZoneVersions(spaceId, { signal }),
  });
  const items = [...(versiones.data?.items ?? [])].sort((a, b) => b.version - a.version);
  const ultima = items[0];
  const [zonas, setZonas] = useState<ZoneDraft[] | null>(null);
  const [elegida, setElegida] = useState(0);
  const [lienzo, setLienzo] = useState({ w: BASE_W, h: BASE_H });
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const { image, show, discard } = useEphemeralImage(null);
  const borrador = zonas ?? desdeVersion(ultima);
  const problemas = zoneProblems(borrador);

  const cambiar = (i: number, cambio: Partial<ZoneDraft>) =>
    setZonas(borrador.map((z, k) => (k === i ? { ...z, ...cambio } : z)));

  const tomar = useMutation({
    mutationFn: () => captureSnapshot(spaceId, nodeId, { purpose: "config", reason: "zone_setup", max_width_px: 320 }),
    onMutate: () => setAviso(null),
    onSuccess: async (blob) => {
      const mapa = await createImageBitmap(blob).catch(() => null);
      const w = mapa?.width ?? BASE_W;
      const h = mapa?.height ?? BASE_H;
      mapa?.close();
      setZonas(borrador.map((z) => ({ ...z, points: rescale(z.points, lienzo.w, w) })));
      setLienzo({ w, h });
      show(blob);
    },
    onError: (e) => {
      const { key, min } = snapshotError(e);
      setAviso({ text: tx(key, min ? { min } : undefined), error: true });
    },
  });

  const publicar = useMutation({
    mutationFn: () =>
      createZoneVersion(spaceId, {
        zones: borrador.map((z) => ({ name: z.name, polygon_px: z.points, active: z.active })),
        image_width_px: lienzo.w,
        node_id: nodeId,
      }),
    onSuccess: (v) => {
      setAviso({ text: tx("detection.zones.published", { n: v.version }) });
      setZonas(null);
      void cliente.invalidateQueries({ queryKey: ["detection", "zones", spaceId] });
    },
    onError: (e) => {
      const status = e instanceof DetectionError ? e.status : 0;
      const clave =
        status === 409 ? "detection.zones.noCount" : status === 422 ? "detection.zones.invalid" : snapshotError(e).key;
      setAviso({ text: tx(clave), error: true });
    },
  });

  const intentar = () => {
    const primero = problemas.findIndex(Boolean);
    if (primero >= 0) {
      setElegida(primero);
      setAviso({ text: tx("detection.zones.invalid"), error: true });
      return;
    }
    publicar.mutate();
  };

  const agregar = () => {
    setZonas([...borrador, { key: nuevaClave(), name: `zona-${borrador.length + 1}`, active: true, points: [] }]);
    setElegida(borrador.length);
  };
  const quitar = (i: number) => {
    setZonas(borrador.filter((_, k) => k !== i));
    setElegida(Math.max(0, Math.min(elegida, borrador.length - 2)));
  };

  return (
    <Module
      title={tx("detection.zones.title")}
      hint={tx("detection.zones.hint")}
      icon={Shapes}
      action={
        <Button onClick={intentar} disabled={publicar.isPending || borrador.length === 0}>
          <Upload size={14} aria-hidden="true" />
          {tx("detection.zones.publish", { n: (ultima?.version ?? 0) + 1 })}
        </Button>
      }
    >
      <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <div className="flex flex-col gap-2">
          <ZoneCanvas
            imageUrl={image?.url ?? null}
            width={lienzo.w}
            height={lienzo.h}
            zones={borrador}
            selected={elegida}
            onChange={(i, points: Px[]) => cambiar(i, { points })}
          />
          <p className="text-xs text-fg-2">{tx("detection.zones.help")}</p>
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="outline"
              onClick={() => tomar.mutate()}
              disabled={tomar.isPending}
              aria-busy={tomar.isPending}
            >
              <Camera size={14} aria-hidden="true" />
              {tx(image ? "detection.zones.recapture" : "detection.zones.capture")}
            </Button>
            {image ? (
              <Button variant="ghost" onClick={discard}>
                {tx("detection.zones.discard")}
              </Button>
            ) : (
              <span className="text-xs text-fg-2">{tx("detection.zones.noImage")}</span>
            )}
          </div>
          {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
        </div>
        <div className="flex flex-col gap-3">
          <ul className="flex flex-col gap-2" aria-label={tx("detection.zones.title")}>
            {borrador.map((z, i) => {
              const problema = problemas[i];
              const idNombre = `zone-name-${z.key}`;
              return (
                <li
                  key={z.key}
                  className={cn(
                    "flex flex-col gap-1.5 rounded-control border p-2 transition-colors duration-(--dur-fast) motion-reduce:transition-none",
                    i === elegida ? "border-accent bg-accent-soft" : "border-border bg-surface",
                  )}
                >
                  <div className="flex items-center gap-2">
                    <Button
                      variant="ghost"
                      size="icon"
                      aria-pressed={i === elegida}
                      aria-label={tx("detection.zones.edit", { name: z.name || "—" })}
                      onClick={() => setElegida(i)}
                    >
                      <Shapes size={14} aria-hidden="true" />
                    </Button>
                    <label htmlFor={idNombre} className="sr-only">
                      {tx("detection.zones.name")}
                    </label>
                    <input
                      id={idNombre}
                      value={z.name}
                      maxLength={40}
                      aria-invalid={problema === "name" || problema === "dup"}
                      aria-describedby={problema ? `${idNombre}-err` : undefined}
                      onFocus={() => setElegida(i)}
                      onChange={(e) => cambiar(i, { name: e.target.value.toLowerCase() })}
                      className="h-(--control-h) min-w-0 flex-1 rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
                    />
                    <Button
                      variant="ghost"
                      size="icon"
                      aria-label={tx("detection.zones.clear")}
                      onClick={() => cambiar(i, { points: [] })}
                    >
                      <Eraser size={14} aria-hidden="true" />
                    </Button>
                    <Button
                      variant="ghost"
                      size="icon"
                      aria-label={tx("detection.zones.remove", { name: z.name || "—" })}
                      onClick={() => quitar(i)}
                    >
                      <Trash2 size={14} aria-hidden="true" />
                    </Button>
                  </div>
                  <div className="flex items-center justify-between gap-2 text-xs text-fg-2">
                    <label className="inline-flex items-center gap-1.5">
                      <input
                        type="checkbox"
                        checked={z.active}
                        onChange={(e) => cambiar(i, { active: e.target.checked })}
                        className="size-4 accent-(--accent)"
                      />
                      {tx("detection.zones.active")}
                    </label>
                    <span className="num">{tx("detection.zones.points", { n: z.points.length })}</span>
                  </div>
                  {problema ? (
                    <p id={`${idNombre}-err`} className="text-xs text-critical-fg">
                      {tx(PROBLEM_KEY[problema])}
                    </p>
                  ) : null}
                </li>
              );
            })}
          </ul>
          <Button variant="outline" onClick={agregar} disabled={!canAddZone(borrador)}>
            <Plus size={14} aria-hidden="true" />
            {tx("detection.zones.add")}
          </Button>
          <Versions items={items} />
        </div>
      </div>
    </Module>
  );
}
