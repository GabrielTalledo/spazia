// Tienda de preferencias (FE-95): lee y guarda `spazia.prefs.v1`, reasigna atributos sin recargar y avisa a sus oyentes.
// Se sincroniza entre pestañas con el evento `storage` y sigue al sistema cuando el modo es «system».
import { loadFontsFor } from "./fonts";
import {
  DEFAULT_PREFS,
  PRESETS,
  STORAGE_KEY,
  applyPrefs,
  loadPrefs,
  savePrefs,
  type PrefKey,
  type Prefs,
} from "./prefs";

let estado: Prefs = DEFAULT_PREFS;
const oyentes = new Set<() => void>();
/** Oyentes de los cambios que hace la persona (no los que llegan del perfil ni de otra pestaña): los sube al perfil. */
const cambiosPropios = new Set<(prefs: Prefs) => void>();

/** El ancho se lee siempre: así la barra angosta no se despliega al llegar el perfil, otra pestaña o un cambio de tema (M5). */
function entorno() {
  return {
    prefersDark: window.matchMedia("(prefers-color-scheme: dark)").matches,
    reducedMotion: window.matchMedia("(prefers-reduced-motion: reduce)").matches,
    width: window.innerWidth,
  };
}

function publicar(prefs: Prefs): void {
  estado = prefs;
  applyPrefs(prefs, document.documentElement, entorno());
  void loadFontsFor(prefs);
  oyentes.forEach((oyente) => oyente());
}

/** Arranque: lee lo guardado y deja los atributos como los dejó el guion previo al pintado. */
export function initPrefs(): void {
  publicar(loadPrefs(window.localStorage));
  window.addEventListener("storage", (evento) => {
    if (evento.key === STORAGE_KEY) publicar(loadPrefs(window.localStorage));
  });
  window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => publicar(estado));
  // Cruzar el umbral de ancho pliega o despliega la barra sin recargar; la preferencia guardada no cambia.
  window.matchMedia("(min-width: 1280px)").addEventListener("change", () => publicar(estado));
}

function cambiarPorLaPersona(siguiente: Prefs): void {
  savePrefs(window.localStorage, siguiente);
  publicar(siguiente);
  cambiosPropios.forEach((oyente) => oyente(siguiente));
}

export function setPref<K extends PrefKey>(clave: K, valor: Prefs[K]): void {
  // Plegar la barra es disposición de la ventana, no un cambio de estilo: no saca del preajuste elegido.
  const preset = clave === "sidebarCollapsed" ? estado.preset : "custom";
  cambiarPorLaPersona({ ...estado, [clave]: valor, preset } as Prefs);
}

export function setPreset(id: "spazia" | "classic"): void {
  cambiarPorLaPersona({ ...PRESETS[id], sidebarCollapsed: estado.sidebarCollapsed });
}

/** Aplica lo guardado en el perfil (FE-95): reemplaza la copia local sin volver a subirla. */
export function replacePrefs(prefs: Prefs): void {
  savePrefs(window.localStorage, prefs);
  publicar(prefs);
}

/** Avisa de cada cambio hecho por la persona en esta pestaña. */
export function onOwnChange(oyente: (prefs: Prefs) => void): () => void {
  cambiosPropios.add(oyente);
  return () => void cambiosPropios.delete(oyente);
}

export const prefsStore = {
  subscribe(oyente: () => void) {
    oyentes.add(oyente);
    return () => void oyentes.delete(oyente);
  },
  getSnapshot: () => estado,
};
