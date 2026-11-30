// Apoyo de pruebas: aplica preferencias de formato en jsdom, que no trae `matchMedia`.
import { DEFAULT_PREFS, type Prefs } from "../theme/prefs";
import { replacePrefs } from "../theme/store";

export function withPrefs(change: Partial<Prefs> = {}): void {
  window.matchMedia ??= (() => ({ matches: false })) as unknown as typeof window.matchMedia;
  replacePrefs({ ...DEFAULT_PREFS, ...change });
}
