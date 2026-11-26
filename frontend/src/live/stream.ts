// Cliente del flujo SSE único (D-08, SPEC-008 R9, R10): escribe la caché con el evento `state`, vigila el latido y pasa a sondeo.
// El navegador reanuda solo con Last-Event-ID y respeta `retry`; si el flujo se cierra del todo, se reabre y se relee el estado.
import type { QueryClient } from "@tanstack/react-query";
import type { CurrentConditions } from "../api/endpoints";
import { keys } from "../api/queries";

export type LiveMode = "connecting" | "live" | "polling" | "offline";
export type StreamEventName = "alert" | "command";

export const HEARTBEAT_MS = 15_000;
/** Dos latidos perdidos más un margen de red antes de declarar el flujo caído. */
export const WATCHDOG_MS = 2 * HEARTBEAT_MS + 1_000;
export const POLL_MS = 30_000;
/** Las series de un espacio se invalidan como mucho una vez por minuto aunque lleguen eventos seguidos. */
export const SERIES_INVALIDATE_MS = 60_000;
const REOPEN_MS = 5_000;

export interface SourceLike {
  readyState: number;
  addEventListener(tipo: string, escucha: (evento: MessageEvent) => void): void;
  close(): void;
}

export interface LiveDeps {
  queryClient: QueryClient;
  createSource?: (url: string) => SourceLike;
  win?: Pick<Window, "addEventListener" | "removeEventListener">;
  isOnline?: () => boolean;
}

type Listener = () => void;
type Forward = (tipo: StreamEventName, datos: unknown, id: string) => void;

export class LiveClient {
  mode: LiveMode = "connecting";
  lastEventId = "";
  private source: SourceLike | null = null;
  private watchdog: ReturnType<typeof setTimeout> | undefined;
  private poller: ReturnType<typeof setInterval> | undefined;
  private reopenTimer: ReturnType<typeof setTimeout> | undefined;
  private reopened = false;
  private listeners = new Set<Listener>();
  private forwards = new Set<Forward>();
  private lastSeriesInvalidation = new Map<string, number>();
  private pendingSeries = new Map<string, ReturnType<typeof setTimeout>>();
  private readonly qc: QueryClient;
  private readonly create: (url: string) => SourceLike;
  private readonly win: Pick<Window, "addEventListener" | "removeEventListener">;
  private readonly online: () => boolean;

  constructor(deps: LiveDeps) {
    this.qc = deps.queryClient;
    this.create = deps.createSource ?? ((url) => new EventSource(url, { withCredentials: true }));
    this.win = deps.win ?? window;
    this.online = deps.isOnline ?? (() => navigator.onLine);
  }

  subscribe = (aviso: Listener) => {
    this.listeners.add(aviso);
    return () => void this.listeners.delete(aviso);
  };
  getMode = () => this.mode;
  /** Las alertas y las órdenes las consumen sus propias vistas (F2); aquí solo se reenvían. */
  onEvent(escucha: Forward) {
    this.forwards.add(escucha);
    return () => void this.forwards.delete(escucha);
  }

  start() {
    this.win.addEventListener("online", this.handleOnline);
    this.win.addEventListener("offline", this.handleOffline);
    if (this.online()) this.open();
    else this.setMode("offline");
  }

  stop() {
    this.win.removeEventListener("online", this.handleOnline);
    this.win.removeEventListener("offline", this.handleOffline);
    this.teardown();
    for (const temporizador of this.pendingSeries.values()) clearTimeout(temporizador);
    this.pendingSeries.clear();
  }

  private setMode(modo: LiveMode) {
    if (this.mode === modo) return;
    this.mode = modo;
    for (const aviso of this.listeners) aviso();
  }

  private open() {
    this.setMode("connecting");
    const fuente = this.create("/api/v1/stream");
    this.source = fuente;
    this.armWatchdog();
    fuente.addEventListener("open", this.activity);
    fuente.addEventListener("heartbeat", this.activity);
    fuente.addEventListener("state", (e) => {
      this.activity(e);
      this.handleState(e);
    });
    fuente.addEventListener("resync", (e) => {
      this.activity(e);
      this.refetchEverything();
    });
    for (const tipo of ["alert", "command"] as const) {
      fuente.addEventListener(tipo, (e) => {
        this.activity(e);
        this.forward(tipo, e);
      });
    }
    fuente.addEventListener("error", () => {
      // CONNECTING (0): el navegador reintenta solo con Last-Event-ID; CLOSED (2): hay que reabrirlo a mano.
      if (fuente.readyState !== 2 || this.source !== fuente) return;
      this.source = null;
      this.goPolling();
      this.reopenTimer = setTimeout(() => this.reopen(), REOPEN_MS);
    });
  }

  private reopen() {
    this.reopenTimer = undefined;
    if (!this.online()) return;
    // Una conexión nueva no puede enviar Last-Event-ID: al abrirla se relee el estado.
    this.reopened = true;
    this.open();
  }

  private readonly activity = (e?: Event) => {
    const id = e && "lastEventId" in e ? (e as MessageEvent).lastEventId : "";
    if (id) this.lastEventId = id;
    this.armWatchdog();
    const veniaDeSondeo = this.mode === "polling";
    this.stopPolling();
    this.setMode("live");
    if (this.reopened || veniaDeSondeo) {
      this.reopened = false;
      this.refetchCurrent();
    }
  };

  private armWatchdog() {
    clearTimeout(this.watchdog);
    this.watchdog = setTimeout(() => this.goPolling(), WATCHDOG_MS);
  }

  private goPolling() {
    clearTimeout(this.watchdog);
    this.watchdog = undefined;
    if (this.poller === undefined) this.poller = setInterval(() => this.refetchCurrent(), POLL_MS);
    this.setMode("polling");
  }

  private stopPolling() {
    clearInterval(this.poller);
    this.poller = undefined;
  }

  /** Sondeo con If-None-Match: la función de consulta reenvía el ETag guardado (api/http.ts). */
  private refetchCurrent() {
    void this.qc.refetchQueries({ queryKey: keys.currentAll, type: "active" });
  }

  private refetchEverything() {
    void this.qc.invalidateQueries({ queryKey: keys.currentAll, refetchType: "active" });
    void this.qc.invalidateQueries({ queryKey: ["series"], refetchType: "active" });
  }

  private handleState(e: MessageEvent) {
    const estado = parse<CurrentConditions>(e.data);
    if (!estado) return;
    const previo = this.qc.getQueryData<CurrentConditions>(keys.current(estado.space_id));
    if (!previo || previo.version <= estado.version) this.qc.setQueryData(keys.current(estado.space_id), estado);
    this.invalidateSeries(estado.space_id);
  }

  private invalidateSeries(spaceId: string) {
    if (this.pendingSeries.has(spaceId)) return;
    const ultima = this.lastSeriesInvalidation.get(spaceId) ?? -Infinity;
    const espera = Math.max(0, ultima + SERIES_INVALIDATE_MS - Date.now());
    const lanzar = () => {
      this.pendingSeries.delete(spaceId);
      this.lastSeriesInvalidation.set(spaceId, Date.now());
      void this.qc.invalidateQueries({ queryKey: keys.seriesOf(spaceId), refetchType: "active" });
    };
    if (espera === 0) lanzar();
    else this.pendingSeries.set(spaceId, setTimeout(lanzar, espera));
  }

  private forward(tipo: StreamEventName, e: MessageEvent) {
    const datos = parse<unknown>(e.data);
    for (const escucha of this.forwards) escucha(tipo, datos, e.lastEventId);
  }

  private teardown() {
    this.source?.close();
    this.source = null;
    clearTimeout(this.watchdog);
    clearTimeout(this.reopenTimer);
    this.reopenTimer = undefined;
    this.stopPolling();
  }

  private readonly handleOffline = () => {
    this.teardown();
    this.setMode("offline");
  };

  private readonly handleOnline = () => {
    this.teardown();
    this.reopened = true;
    this.open();
  };
}

function parse<T>(texto: unknown): T | null {
  try {
    return JSON.parse(String(texto)) as T;
  } catch {
    return null;
  }
}
