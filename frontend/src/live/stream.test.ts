// D-08 y OC-03 con reloj falso: el evento state escribe la caché, dos latidos perdidos pasan a sondeo con ETag y en reposo ≤ 3 peticiones/min.
import { QueryClient, QueryObserver } from "@tanstack/react-query";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getCurrent, type CurrentConditions } from "../api/endpoints";
import { clearEtags } from "../api/http";
import { createQueryClient, keys } from "../api/queries";
import { alignedWindow } from "../api/window";
import { LiveClient, POLL_MS, WATCHDOG_MS, type SourceLike } from "./stream";

type Escucha = (e: MessageEvent) => void;

class FakeSource implements SourceLike {
  readyState = 1;
  closed = false;
  private escuchas = new Map<string, Escucha[]>();
  addEventListener(tipo: string, escucha: Escucha) {
    this.escuchas.set(tipo, [...(this.escuchas.get(tipo) ?? []), escucha]);
  }
  close() {
    this.closed = true;
  }
  emit(tipo: string, datos: unknown = {}, id = "") {
    const evento = new MessageEvent(tipo, { data: JSON.stringify(datos), lastEventId: id });
    for (const escucha of this.escuchas.get(tipo) ?? []) escucha(evento);
  }
}

const estado = (version: number, valor: number | null = 20): CurrentConditions => ({
  space_id: "s1",
  version,
  variables: [{ code: "temp", value: valor, ts: "2026-11-25T10:00:00Z" }],
  occupancy: { count: null, level: null, ts: null },
});

let fuentes: FakeSource[];
let qc: QueryClient;
let cliente: LiveClient;
let peticiones: { url: string; inm: string | null }[];
let desuscribir: () => void;

beforeEach(async () => {
  vi.useFakeTimers();
  clearEtags();
  fuentes = [];
  peticiones = [];
  vi.stubGlobal(
    "fetch",
    vi.fn((url: string, init: RequestInit) => {
      const inm = (init.headers as Record<string, string>)["If-None-Match"] ?? null;
      peticiones.push({ url, inm });
      if (inm) return Promise.resolve(new Response(null, { status: 304 }));
      return Promise.resolve(
        new Response(JSON.stringify(estado(1)), {
          status: 200,
          headers: { ETag: '"v1"', "Content-Type": "application/json" },
        }),
      );
    }),
  );
  qc = createQueryClient();
  const observador = new QueryObserver(qc, { queryKey: keys.current("s1"), queryFn: () => getCurrent("s1") });
  desuscribir = observador.subscribe(() => undefined);
  await vi.advanceTimersByTimeAsync(0);
  peticiones.length = 0;
  cliente = new LiveClient({
    queryClient: qc,
    createSource: () => {
      const f = new FakeSource();
      fuentes.push(f);
      return f;
    },
    win: { addEventListener: () => undefined, removeEventListener: () => undefined },
    isOnline: () => true,
  });
  cliente.start();
});

afterEach(() => {
  cliente.stop();
  desuscribir();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("flujo en vivo (D-08)", () => {
  it("el evento state actualiza la caché sin petición y guarda el Last-Event-ID", async () => {
    fuentes[0].emit("state", estado(2, 31), "2");
    await vi.advanceTimersByTimeAsync(10);
    expect(qc.getQueryData<CurrentConditions>(keys.current("s1"))?.variables[0].value).toBe(31);
    expect(peticiones).toHaveLength(0);
    expect(cliente.mode).toBe("live");
    expect(cliente.lastEventId).toBe("2");
  });

  it("ignora un state más viejo que el de la caché", async () => {
    fuentes[0].emit("state", estado(5, 31), "5");
    fuentes[0].emit("state", estado(4, 10), "4");
    expect(qc.getQueryData<CurrentConditions>(keys.current("s1"))?.version).toBe(5);
  });

  it("dos latidos perdidos pasan a sondeo cada 30 s con If-None-Match", async () => {
    fuentes[0].emit("heartbeat");
    await vi.advanceTimersByTimeAsync(WATCHDOG_MS - 1);
    expect(cliente.mode).toBe("live");
    await vi.advanceTimersByTimeAsync(1);
    expect(cliente.mode).toBe("polling");
    await vi.advanceTimersByTimeAsync(POLL_MS);
    expect(peticiones).toHaveLength(1);
    expect(peticiones[0].inm).toBe('"v1"');
    expect(peticiones[0].url).toBe("/api/v1/spaces/s1/current");
  });

  it("un latido devuelve a «en vivo» y detiene el sondeo", async () => {
    await vi.advanceTimersByTimeAsync(WATCHDOG_MS);
    expect(cliente.mode).toBe("polling");
    fuentes[0].emit("heartbeat");
    await vi.advanceTimersByTimeAsync(0);
    peticiones.length = 0;
    await vi.advanceTimersByTimeAsync(POLL_MS - 1_000);
    expect(cliente.mode).toBe("live");
    expect(peticiones).toHaveLength(0);
  });

  it("resync relee el estado actual", async () => {
    fuentes[0].emit("resync", { reason: "gap" });
    await vi.advanceTimersByTimeAsync(10);
    expect(peticiones).toHaveLength(1);
  });

  it("flujo cerrado: sondea, reabre y relee el estado", async () => {
    fuentes[0].readyState = 2;
    fuentes[0].emit("error");
    expect(cliente.mode).toBe("polling");
    await vi.advanceTimersByTimeAsync(5_000);
    expect(fuentes).toHaveLength(2);
    fuentes[1].emit("open");
    await vi.advanceTimersByTimeAsync(10);
    expect(cliente.mode).toBe("live");
    expect(peticiones).toHaveLength(1);
  });

  it("OC-03: en reposo, con el flujo activo o caído, no pasa de 3 peticiones por minuto", async () => {
    const minuto = 60_000;
    for (let i = 0; i < 5; i++) {
      fuentes[0].emit("heartbeat");
      await vi.advanceTimersByTimeAsync(15_000);
    }
    expect(peticiones).toHaveLength(0);
    peticiones.length = 0;
    await vi.advanceTimersByTimeAsync(10 * minuto);
    expect(peticiones.length / 10).toBeLessThanOrEqual(3);
  });
});

describe("ventana alineada (X-19)", () => {
  it("to y from caen en la rejilla de 5 min", () => {
    const ahora = Date.parse("2026-11-25T10:07:31Z");
    const v = alignedWindow(ahora, 3_600_000);
    expect(v.to).toBe("2026-11-25T10:05:00.000Z");
    expect(v.from).toBe("2026-11-25T09:05:00.000Z");
  });
});
