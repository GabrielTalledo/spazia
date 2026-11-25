// Preferencias de apariencia (FE-95, DLT-021): valores válidos, preajustes, validación por campo y atributos de <html>.
// Los valores sin respaldo vuelven al defecto; el guion previo al pintado (prepaint.js) repite esta tabla y una prueba los compara.

export const OPTIONS = {
  mode: ["system", "light", "dark"],
  accent: [
    "spazia",
    "oceano",
    "verde-azulado",
    "tinta",
    "arena",
    "esmeralda",
    "indigo",
    "terracota",
    "violeta",
    "lima",
  ],
  fontBody: [
    "public-sans",
    "inter",
    "geist",
    "manrope",
    "jakarta",
    "dm-sans",
    "ibm-plex",
    "source-sans",
    "work-sans",
    "lexend",
    "atkinson",
    "system",
  ],
  fontDisplay: [
    "same",
    "public-sans",
    "inter",
    "geist",
    "manrope",
    "jakarta",
    "dm-sans",
    "ibm-plex",
    "source-sans",
    "work-sans",
    "lexend",
    "atkinson",
    "system",
  ],
  textSize: ["normal", "large", "xlarge"],
  radius: ["sharp", "soft", "round"],
  corner: ["circular", "continuous"],
  density: ["compact", "comfortable", "roomy"],
  depth: ["flat", "soft", "raised"],
  motion: ["reduced", "functional", "expressive"],
  sidebarLayout: ["classic", "floating"],
  contentWidth: ["full", "centered"],
  hourFormat: ["24h", "12h"],
  dateFormat: ["numeric", "short", "long"],
  backdrop: ["none", "subtle"],
  preset: ["spazia", "classic", "custom"],
} as const;

type Options = typeof OPTIONS;
export type FontId = Options["fontBody"][number] | Options["fontDisplay"][number];
export type Prefs = {
  [K in keyof Options]: Options[K][number];
} & { sidebarCollapsed: boolean };
export type PrefKey = keyof Prefs;

export const STORAGE_KEY = "spazia.prefs.v1";

export const PRESETS: Record<"spazia" | "classic", Prefs> = {
  spazia: {
    mode: "system",
    accent: "spazia",
    fontBody: "public-sans",
    fontDisplay: "same",
    textSize: "normal",
    radius: "soft",
    corner: "circular",
    density: "compact",
    depth: "flat",
    motion: "functional",
    sidebarLayout: "classic",
    sidebarCollapsed: false,
    contentWidth: "full",
    hourFormat: "24h",
    dateFormat: "numeric",
    backdrop: "none",
    preset: "spazia",
  },
  classic: {
    mode: "system",
    accent: "oceano",
    fontBody: "public-sans",
    fontDisplay: "same",
    textSize: "large",
    radius: "round",
    corner: "circular",
    density: "comfortable",
    depth: "soft",
    motion: "expressive",
    sidebarLayout: "classic",
    sidebarCollapsed: false,
    contentWidth: "full",
    hourFormat: "24h",
    dateFormat: "numeric",
    backdrop: "subtle",
    preset: "classic",
  },
};

export const DEFAULT_PREFS: Prefs = PRESETS.spazia;

/** Valida campo por campo: lo inválido o ausente toma el valor del preajuste «Spazia». */
export function parsePrefs(raw: unknown): Prefs {
  const origen = typeof raw === "object" && raw !== null ? (raw as Record<string, unknown>) : {};
  const salida: Record<string, unknown> = { ...DEFAULT_PREFS };
  for (const clave of Object.keys(OPTIONS) as (keyof Options)[]) {
    const valor = origen[clave];
    if ((OPTIONS[clave] as readonly unknown[]).includes(valor)) salida[clave] = valor;
  }
  if (typeof origen.sidebarCollapsed === "boolean") salida.sidebarCollapsed = origen.sidebarCollapsed;
  return salida as Prefs;
}

export function loadPrefs(storage: Pick<Storage, "getItem"> | null): Prefs {
  try {
    const texto = storage?.getItem(STORAGE_KEY);
    return parsePrefs(texto ? JSON.parse(texto) : null);
  } catch {
    return DEFAULT_PREFS;
  }
}

export function savePrefs(storage: Pick<Storage, "setItem"> | null, prefs: Prefs): void {
  try {
    storage?.setItem(STORAGE_KEY, JSON.stringify({ v: 1, ...prefs }));
  } catch {
    // Almacenamiento bloqueado: la preferencia vale solo en esta sesión.
  }
}

export interface Entorno {
  prefersDark: boolean;
  reducedMotion: boolean;
  /** Ancho de ventana; solo se pasa al primer pintado para plegar la barra en pantallas angostas. */
  width?: number;
}

/** Reasigna los atributos de <html>; los tokens de tokens.css hacen el resto (R1). */
export function applyPrefs(prefs: Prefs, root: HTMLElement, entorno: Entorno): void {
  const fijar = (nombre: string, valor: string) => root.setAttribute(`data-${nombre}`, valor);
  fijar("mode", prefs.mode === "system" ? (entorno.prefersDark ? "dark" : "light") : prefs.mode);
  fijar("accent", prefs.accent);
  fijar("font", prefs.fontBody);
  fijar("font-display", prefs.fontDisplay === "same" ? prefs.fontBody : prefs.fontDisplay);
  fijar("text", prefs.textSize);
  fijar("radius", prefs.radius);
  fijar("corner", prefs.corner);
  fijar("density", prefs.density);
  fijar("depth", prefs.depth);
  fijar("motion", entorno.reducedMotion ? "reduced" : prefs.motion);
  fijar("sidebar", prefs.sidebarLayout);
  const angosta = entorno.width !== undefined && entorno.width < 1280;
  fijar("sidebar-state", prefs.sidebarCollapsed || angosta ? "collapsed" : "expanded");
  fijar("width", prefs.contentWidth);
  fijar("backdrop", prefs.backdrop);
}
