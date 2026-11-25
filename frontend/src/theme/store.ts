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

function entorno(width?: number) {
  return {
    prefersDark: window.matchMedia("(prefers-color-scheme: dark)").matches,
    reducedMotion: window.matchMedia("(prefers-reduced-motion: reduce)").matches,
    width,
  };
}

function publicar(prefs: Prefs, width?: number): void {
  estado = prefs;
  applyPrefs(prefs, document.documentElement, entorno(width));
  void loadFontsFor(prefs);
  oyentes.forEach((oyente) => oyente());
}

/** Arranque: lee lo guardado y deja los atributos como los dejó el guion previo al pintado. */
export function initPrefs(): void {
  publicar(loadPrefs(window.localStorage), window.innerWidth);
  window.addEventListener("storage", (evento) => {
    if (evento.key === STORAGE_KEY) publicar(loadPrefs(window.localStorage));
  });
  window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => publicar(estado));
}

export function setPref<K extends PrefKey>(clave: K, valor: Prefs[K]): void {
  const siguiente = { ...estado, [clave]: valor, preset: "custom" } as Prefs;
  savePrefs(window.localStorage, siguiente);
  publicar(siguiente);
}

export function setPreset(id: "spazia" | "classic"): void {
  savePrefs(window.localStorage, PRESETS[id]);
  publicar(PRESETS[id]);
}

export const prefsStore = {
  subscribe(oyente: () => void) {
    oyentes.add(oyente);
    return () => void oyentes.delete(oyente);
  },
  getSnapshot: () => estado,
};
