// Vista del mapa (FE-50, FE-104, FE-105, FE-106, FE-41, FE-98): capas sobre el contorno, edición, ficha, fotos, QR y varios espacios.
// Base: la vista de mapa del MVP (feat/panel-moderno, features/mapa: lienzo con barra de capas y panel lateral), reconstruida con
// los módulos del panel (Module), el selector segmentado del historial y tipos de contracts/openapi.
import { MapPinned, PencilLine, Radio, SlidersHorizontal } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { useMe } from "../../app/useSession";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { useCurrent, useSpaceDetail } from "../../routes/panel/hooks/usePanelData";
import { Module } from "../../routes/panel/Module";
import { NativeSelect } from "../spaces/NativeSelect";
import { PhotoGallery } from "../spaces/PhotoGallery";
import { SpaceQr } from "../spaces/SpaceQr";
import { SpaceSheet } from "../spaces/SpaceSheet";
import { spacesMessages } from "../spaces/messages";
import { BandsTool, ZonesList } from "./BandsTool";
import { BoundaryTool, NodeTool, nodeName } from "./EditTools";
import { centroid, ringOf, squareAround, type LonLat } from "./geo";
import { useMapLayers, useSpaceNodes, useZones } from "./hooks";
import { LayerReadout, spaceColor, useAllSpacesShapes } from "./MapShapes";
import { LayerSelector, Legend } from "./LayerControls";
import { MapCanvas } from "./MapCanvas";
import { bandFor, layerReading, levelFill, LAYERS, type LayerId } from "./layers";
import { mapMessages } from "./messages";

registerMessages(mapMessages);
registerMessages(spacesMessages);

type Modo = "view" | "boundary" | "node" | "bands";
const LIMA: LonLat = [-77.0428, -12.0464];

export default function MapView() {
  const { espacios, status } = useSpaces();
  const [params, setParams] = useSearchParams();
  const elegido = params.get(SPACE_PARAM);
  const capaUrl = params.get("layer");
  const capa: LayerId = LAYERS.includes(capaUrl as LayerId) ? (capaUrl as LayerId) : "occupancy";
  const cambiar = (clave: string, valor: string) =>
    setParams((p) => {
      const s = new URLSearchParams(p);
      s.set(clave, valor);
      return s;
    });

  const titulo = <h1 className="text-title font-semibold text-fg">{t("route.map")}</h1>;
  if (status === "pending") return <Skeleton className="h-[32rem]" />;
  if (espacios.length === 0)
    return (
      <div className="flex flex-col gap-(--gap)">
        {titulo}
        <EmptyState icon={MapPinned} title={t("spaces.empty.title")} hint={t("spaces.empty.hint")} />
      </div>
    );
  const todos = elegido === "all" && espacios.length > 1;
  const activo = espacios.find((e) => e.slug === elegido) ?? espacios[0];

  const barra = (
    <div className="flex flex-wrap items-end gap-x-3 gap-y-2">
      <label className="flex flex-col gap-1 text-sm text-fg-2">
        {t("shell.space")}
        <NativeSelect
          value={todos ? "all" : activo.slug}
          onChange={(e) => cambiar(SPACE_PARAM, e.target.value)}
          className="w-56 max-w-full"
        >
          {espacios.length > 1 ? <option value="all">{t("map.all")}</option> : null}
          {espacios.map((e) => (
            <option key={e.space_id} value={e.slug}>
              {e.name}
            </option>
          ))}
        </NativeSelect>
      </label>
      <LayerSelector value={capa} onChange={(l) => cambiar("layer", l)} />
    </div>
  );
  return (
    <div className="flex flex-col gap-(--gap)">
      {titulo}
      {barra}
      {todos ? (
        <AllSpaces layer={capa} onOpen={(slug) => cambiar(SPACE_PARAM, slug)} />
      ) : (
        <OneSpace key={activo.space_id} spaceId={activo.space_id} layer={capa} />
      )}
    </div>
  );
}

function AllSpaces({ layer, onOpen }: { layer: LayerId; onOpen: (slug: string) => void }) {
  const { shapes, puntos, leyenda, cargando } = useAllSpacesShapes(layer);
  if (cargando) return <Skeleton className="h-[32rem]" />;
  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_20rem]">
      <MapCanvas
        shapes={shapes}
        fitTo={puntos}
        ariaLabel={t("map.ariaAll")}
        onShape={(id) => onOpen(leyenda.find((e) => e.id === id)?.slug ?? "")}
        className="h-[min(36rem,70vh)] min-h-80"
      />
      <Module title={t("map.multi.legend")}>
        <ul className="flex flex-col gap-1">
          {leyenda.map((e) => (
            <li key={e.id}>
              <button
                type="button"
                onClick={() => onOpen(e.slug)}
                aria-label={t("spaces.openMap", { name: e.name })}
                className="flex w-full items-center gap-2 rounded-control px-2 py-1.5 text-left text-sm text-fg hover:bg-hover"
              >
                <span aria-hidden="true" className="size-3 shrink-0 rounded-full" style={{ background: e.color }} />
                <span className="min-w-0 flex-1 truncate font-medium">{e.name}</span>
                <span className="num shrink-0 text-xs text-fg-2">{e.label}</span>
              </button>
            </li>
          ))}
        </ul>
      </Module>
    </div>
  );
}

function OneSpace({ spaceId, layer }: { spaceId: string; layer: LayerId }) {
  const { role } = useMe();
  const editor = role === "operator" || role === "admin";
  const detalle = useSpaceDetail(spaceId);
  const espacio = detalle.data;
  const anillo = ringOf(espacio?.boundary_geojson);
  const conContorno = anillo.length >= 3;
  const capas = useMapLayers(spaceId, conContorno);
  const actual = useCurrent(spaceId);
  const nodos = useSpaceNodes(spaceId, editor);
  const zonas = useZones(spaceId, editor);
  const [modo, setModo] = useState<Modo>("view");
  const [borrador, setBorrador] = useState<LonLat[]>([]);
  const [nodoId, setNodoId] = useState("");
  const [nodoPos, setNodoPos] = useState<LonLat | null>(null);

  if (detalle.isPending) return <Skeleton className="h-[32rem]" />;
  if (!espacio) return <EmptyState icon={MapPinned} title={t("state.errorTitle")} hint={t("state.errorHint")} />;

  const datosCapa = capas.data?.layers.find((l) => l.layer === layer);
  const lectura = layerReading(layer, actual.data, espacio.capacity);
  const banda = datosCapa ? bandFor(lectura.value, datosCapa.bands) : null;
  const color = spaceColor(espacio, 0);
  const listaNodos = nodos.data ?? [];
  const nodoSel = listaNodos.find((n) => n.node_id === nodoId) ?? listaNodos[0];
  const nodoUbicado = nodoSel?.location ? ([nodoSel.location.lon, nodoSel.location.lat] as LonLat) : null;
  const centro = centroid(anillo) ?? LIMA;

  const empezarContorno = () => {
    setBorrador(conContorno ? anillo : squareAround(centro));
    setModo("boundary");
  };
  const empezarNodo = () => {
    setNodoId(nodoSel?.node_id ?? "");
    setNodoPos(nodoUbicado ?? centro);
    setModo("node");
  };
  const herramientas = editor ? (
    <div role="group" aria-label={t("map.tools")} className="flex flex-wrap gap-2">
      <Button variant={modo === "boundary" ? "default" : "outline"} onClick={empezarContorno}>
        <PencilLine size={16} aria-hidden="true" />
        {conContorno ? t("map.editBoundary") : t("map.draw")}
      </Button>
      {conContorno ? (
        <>
          <Button variant={modo === "node" ? "default" : "outline"} onClick={empezarNodo}>
            <Radio size={16} aria-hidden="true" />
            {t("map.placeNode")}
          </Button>
          <Button
            variant={modo === "bands" ? "default" : "outline"}
            disabled={!datosCapa}
            onClick={() => setModo("bands")}
          >
            <SlidersHorizontal size={16} aria-hidden="true" />
            {t("map.editBands")}
          </Button>
        </>
      ) : null}
      <SpaceQr name={espacio.name} slug={espacio.slug} />
    </div>
  ) : null;

  const shapes =
    conContorno || modo === "boundary"
      ? [
          {
            id: espacio.space_id,
            ring: modo === "boundary" ? borrador : anillo,
            stroke: color,
            fill: banda ? levelFill(layer, banda.level) : null,
            label: "",
            selected: modo === "boundary",
          },
        ]
      : [];
  const nodoMapa =
    modo === "node" && nodoPos
      ? { pos: nodoPos, label: nodeName(nodoSel, 0) }
      : editor && nodoUbicado && nodoSel
        ? {
            pos: nodoUbicado,
            label: t("map.node.marker", {
              name: nodeName(nodoSel, listaNodos.indexOf(nodoSel)),
              state: t(nodoSel.online ? "map.node.online" : "map.node.offline"),
            }),
          }
        : null;

  const ficha = (
    <Module title={t("spaces.sheet.title")}>
      <SpaceSheet space={espacio} />
    </Module>
  );
  const fotos = (
    <Module title={t("spaces.photos.title")}>
      <PhotoGallery spaceId={spaceId} canEdit={editor} />
    </Module>
  );
  const zonasMod = editor ? (
    <Module title={t("map.zones.title")}>
      <ZonesList zones={zonas.data} />
    </Module>
  ) : null;

  // Sin contorno no hay nada que dibujar: un aviso compacto y la ficha y las fotos reparten el ancho (H7 de la crítica de F6).
  if (!shapes.length)
    return (
      <div className="flex flex-col gap-(--gap)">
        {herramientas}
        <div className="flex items-start gap-3 rounded-card border border-dashed border-border-strong bg-surface px-(--pad-card) py-3">
          <MapPinned size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-3" />
          <div className="min-w-0">
            <p className="text-base font-medium text-fg">{t("map.noBoundary.title")}</p>
            <p className="text-sm text-fg-2">
              {editor ? t("map.noBoundary.hintEditor") : t("map.noBoundary.hintUser")}
            </p>
          </div>
        </div>
        <div className="grid items-start gap-(--gap) lg:grid-cols-2 2xl:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
          {ficha}
          <div className="flex min-w-0 flex-col gap-(--gap)">
            {fotos}
            {zonasMod}
          </div>
        </div>
      </div>
    );

  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_22rem]">
      <div className="flex min-w-0 flex-col gap-(--gap)">
        {herramientas}
        <MapCanvas
          shapes={shapes}
          fitTo={modo === "boundary" ? borrador : anillo}
          ariaLabel={t("map.aria", { name: espacio.name })}
          node={nodoMapa}
          edit={modo === "boundary" ? { ring: borrador, onChange: setBorrador } : null}
          nodeEdit={modo === "node" ? { onChange: setNodoPos } : null}
          className="h-[min(36rem,70vh)] min-h-80"
        />
        {conContorno ? <LayerReadout layer={layer} reading={lectura} band={banda} unit={datosCapa?.unit} /> : null}
        {conContorno ? <Legend layer={layer} data={datosCapa} /> : null}
      </div>
      <div className="flex min-w-0 flex-col gap-(--gap)">
        {modo === "boundary" ? <BoundaryTool space={espacio} ring={borrador} onDone={() => setModo("view")} /> : null}
        {modo === "node" ? (
          <NodeTool
            space={espacio}
            ring={anillo}
            nodes={listaNodos}
            nodeId={nodoSel?.node_id ?? ""}
            onNode={(id) => {
              setNodoId(id);
              const n = listaNodos.find((x) => x.node_id === id);
              setNodoPos(n?.location ? [n.location.lon, n.location.lat] : centro);
            }}
            pos={nodoPos}
            onDone={() => setModo("view")}
          />
        ) : null}
        {modo === "bands" && datosCapa ? (
          <BandsTool
            key={`${layer}-${datosCapa.version}`}
            spaceId={spaceId}
            data={datosCapa}
            onDone={() => setModo("view")}
          />
        ) : null}
        {ficha}
        {fotos}
        {zonasMod}
      </div>
    </div>
  );
}
