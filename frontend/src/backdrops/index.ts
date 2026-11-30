// Registro único de los fondos animados opcionales (FE-206, DLT-051). Para retirarlos: borrar esta carpeta y la línea
// `import "./backdrops"` de main.tsx; lo guardado cae a «none». Cada dibujo es un fragmento propio, pedido solo al activarlo.
import { EXTRA_BACKDROPS, type BackdropId, type ExtraBackdrop } from "../theme/prefs";
import { prefsStore } from "../theme/store";
import type { CreateScene } from "./engine";

/** Un `import()` por fondo: activar uno no descarga los demás. */
const SCENES: Partial<Record<BackdropId, () => Promise<CreateScene>>> = {
  nodes: () => import("./nodes").then((m) => m.nodes),
  contours: () => import("./contours").then((m) => m.contours),
  halos: () => import("./halos").then((m) => m.halos),
  daylight: () => import("./daylight").then((m) => m.daylight),
};

/** Trazo de la miniatura de cada fondo en una caja de 192 × 48: se ve en Apariencia sin descargar el dibujo. */
const MOTIFS: [BackdropId, ExtraBackdrop["motif"]][] = [
  [
    "nodes",
    {
      d: "M26 34 52 15 82 29 114 11 142 32 168 17M26 34l34 5 22-10 28 9 32-6M52 15l8 24M114 11l-4 27",
      dots: "M26 34h0M52 15h0M82 29h0M114 11h0M142 32h0M168 17h0M60 39h0M110 38h0",
    },
  ],
  [
    "contours",
    {
      d: "M0 18C26 2 46 30 78 20S128 2 192 14M0 29C28 15 50 41 84 31s52-22 108-8M0 40c30-12 54 12 90 2s60-12 102-2M128 31c10-8 30-6 24 3s-32 5-24-3",
    },
  ],
  [
    "halos",
    {
      d: "M32 20a15 15 0 1 0 30 0a15 15 0 1 0-30 0M108 27a18 18 0 1 0 36 0a18 18 0 1 0-36 0M76 15a8 8 0 1 0 16 0a8 8 0 1 0-16 0",
      filled: true,
    },
  ],
  ["daylight", { d: "M44 41C60 18 132 18 148 41ZM88 16a8 8 0 1 0 16 0a8 8 0 1 0-16 0M24 41h144", filled: true }],
];

/** Crea el contenedor al momento y pinta cuando llega el dibujo; si la descarga falla, queda sin fondo. */
function mount(id: BackdropId, host: HTMLElement): () => void {
  let stop: (() => void) | undefined;
  let cancelled = false;
  const scene = SCENES[id];
  if (scene) {
    Promise.all([import("./engine"), scene()]).then(
      ([engine, create]) => {
        if (!cancelled) stop = engine.paint(id, host, create);
      },
      () => undefined,
    );
  }
  return () => {
    cancelled = true;
    stop?.();
  };
}

for (const [id, motif] of MOTIFS) EXTRA_BACKDROPS.push({ id, motif, mount: (host) => mount(id, host) });

let current: BackdropId | undefined;
let remove: (() => void) | undefined;

prefsStore.subscribe(() => {
  const { backdrop } = prefsStore.getSnapshot();
  if (backdrop === current) return;
  current = backdrop;
  remove?.();
  remove = undefined;
  const entry = EXTRA_BACKDROPS.find((f) => f.id === backdrop);
  document.documentElement.toggleAttribute("data-backdrop-live", entry !== undefined);
  if (!entry) return;
  const host = document.body.appendChild(document.createElement("div"));
  host.className = "sp-backdrop";
  host.setAttribute("aria-hidden", "true");
  const stop = entry.mount(host);
  remove = () => {
    stop();
    host.remove();
  };
});
