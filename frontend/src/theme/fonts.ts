// Carga de fuentes alternativas al elegirlas (SPEC-004 R6): la predeterminada es la única del paquete inicial.
// Cada importación dinámica es un fragmento aparte, fuera del grafo inicial de /panel.
import type { FontId, Prefs } from "./prefs";

type Cargador = () => Promise<unknown>;

// Solo las fuentes que se descargan: las predeterminadas y «system» no tienen cargador.
const CARGADORES: Partial<Record<FontId, Cargador>> = {
  "public-sans": () => import("./fonts/public-sans.css"),
  "space-grotesk": () => import("@fontsource-variable/space-grotesk/wght.css"),
  sora: () => import("@fontsource-variable/sora/wght.css"),
  outfit: () => import("@fontsource-variable/outfit/wght.css"),
  inter: () => import("@fontsource-variable/inter/wght.css"),
  geist: () => import("@fontsource-variable/geist/wght.css"),
  manrope: () => import("@fontsource-variable/manrope/wght.css"),
  jakarta: () => import("@fontsource-variable/plus-jakarta-sans/wght.css"),
  "dm-sans": () => import("@fontsource-variable/dm-sans/wght.css"),
  "work-sans": () => import("@fontsource-variable/work-sans/wght.css"),
  lexend: () => import("@fontsource-variable/lexend/wght.css"),
  "source-sans": () => import("@fontsource-variable/source-sans-3/wght.css"),
  "ibm-plex": async () => {
    await import("@fontsource/ibm-plex-sans/400.css");
    await import("@fontsource/ibm-plex-sans/600.css");
  },
  atkinson: async () => {
    await import("@fontsource/atkinson-hyperlegible/400.css");
    await import("@fontsource/atkinson-hyperlegible/700.css");
  },
};

const cargadas = new Map<string, Promise<unknown>>();

/** Descarga la fuente una sola vez; las predeterminadas y «system» no descargan nada. */
export function loadFont(id: FontId): Promise<unknown> {
  const cargador = CARGADORES[id];
  if (!cargador) return Promise.resolve();
  if (!cargadas.has(id))
    cargadas.set(
      id,
      cargador().catch(() => cargadas.delete(id)),
    );
  return cargadas.get(id) as Promise<unknown>;
}

export function loadFontsFor(prefs: Prefs): Promise<unknown> {
  const display = prefs.fontDisplay === "same" ? prefs.fontBody : prefs.fontDisplay;
  return Promise.all([loadFont(prefs.fontBody), loadFont(display)]);
}
