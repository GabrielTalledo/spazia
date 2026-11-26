// Preferencias en el perfil (FE-95, DLT-021): la copia local pinta primero y el perfil la reconcilia al ingresar.
// Con fila guardada manda el perfil; sin fila se sube la copia local. Cada cambio propio se guarda con versión; ante 409 se relee.
import type { components } from "../../api/schema";
import { STORAGE_KEY, parsePrefs, type Prefs } from "../../theme/prefs";
import { onOwnChange, prefsStore, replacePrefs } from "../../theme/store";
import { sendJson, ProblemError } from "./http";

type Values = components["schemas"]["PreferenceValues"];
type Stored = components["schemas"]["Preferences"];
type Write = components["schemas"]["PreferencesWrite"];

const URL_PREFS = "/api/v1/me/preferences";
const ESPERA_MS = 600;

export function toValues(p: Prefs): Values {
  return {
    mode: p.mode,
    accent: p.accent,
    font_body: p.fontBody,
    font_display: p.fontDisplay,
    text_size: p.textSize,
    radius: p.radius,
    corner: p.corner,
    density: p.density,
    depth: p.depth,
    motion: p.motion,
    sidebar_layout: p.sidebarLayout,
    sidebar_collapsed: p.sidebarCollapsed,
    content_width: p.contentWidth,
    hour_format: p.hourFormat,
    date_format: p.dateFormat,
    backdrop: p.backdrop,
    preset: p.preset,
  };
}

/** Lo que llega del perfil se valida campo por campo como la copia local. */
export function fromValues(v: Partial<Values>): Prefs {
  return parsePrefs({
    mode: v.mode,
    accent: v.accent,
    fontBody: v.font_body,
    fontDisplay: v.font_display,
    textSize: v.text_size,
    radius: v.radius,
    corner: v.corner,
    density: v.density,
    depth: v.depth,
    motion: v.motion,
    sidebarLayout: v.sidebar_layout,
    sidebarCollapsed: v.sidebar_collapsed,
    contentWidth: v.content_width,
    hourFormat: v.hour_format,
    dateFormat: v.date_format,
    backdrop: v.backdrop,
    preset: v.preset,
  });
}

let version = 0;
let conectada = false;
let temporizador: ReturnType<typeof setTimeout> | undefined;

function hayCopiaLocal(): boolean {
  try {
    return window.localStorage.getItem(STORAGE_KEY) !== null;
  } catch {
    return false;
  }
}

async function guardar(): Promise<void> {
  const cuerpo: Write = { values: toValues(prefsStore.getSnapshot()), expected_version: version };
  try {
    const guardado = await sendJson<Stored>("PUT", URL_PREFS, cuerpo);
    if (guardado && typeof guardado.version === "number") version = guardado.version;
  } catch (e) {
    // Otra pestaña o equipo guardó antes: manda lo guardado (la interfaz recarga, contrato de setMyPreferences).
    if (e instanceof ProblemError && e.status === 409) void pullPreferences();
  }
}

function programar(): void {
  if (!conectada) return;
  clearTimeout(temporizador);
  temporizador = setTimeout(() => void guardar(), ESPERA_MS);
}

export type PullResult = "ok" | "forbidden" | "unavailable";

/**
 * Lee el perfil y reconcilia. `forbidden` indica una sesión sin segundo factor validado:
 * la cáscara la trata como sin sesión y el ingreso pide el código.
 */
export async function pullPreferences(): Promise<PullResult> {
  let respuesta: Response;
  try {
    respuesta = await fetch(URL_PREFS, { headers: { Accept: "application/json" }, credentials: "same-origin" });
  } catch {
    return "unavailable";
  }
  if (respuesta.status === 403) return "forbidden";
  if (!respuesta.ok) return "unavailable";
  const cuerpo = (await respuesta.json().catch(() => null)) as Stored | null;
  if (!cuerpo || typeof cuerpo.version !== "number" || typeof cuerpo.values !== "object") return "unavailable";
  version = cuerpo.version;
  conectada = true;
  if (cuerpo.stored) replacePrefs(fromValues(cuerpo.values));
  else if (hayCopiaLocal()) programar();
  return "ok";
}

onOwnChange(programar);
