// Sigue la aplicación de un cambio en el nodo (D-06, R14): envía y consulta hasta que el nodo lo confirme o venza el plazo.
// Importado de `nodos/hooks/useApplyTracker.ts` del MVP y generalizado: quien lo usa dice cómo enviar y cómo comprobar.
import { useCallback, useEffect, useRef, useState } from "react";

export type ApplyStatus = "idle" | "pending" | "applied" | "timeout" | "error";

export interface ApplyState {
  status: ApplyStatus;
  sentAt: number | null;
  /** Segundos entre el envío y la confirmación observados en el navegador. */
  elapsedS: number | null;
}

const IDLE: ApplyState = { status: "idle", sentAt: null, elapsedS: null };
export const POLL_MS = 2000;
export const GIVE_UP_MS = 120_000;

const sleep = (ms: number, signal: AbortSignal) =>
  new Promise<void>((resolve) => {
    const temporizador = setTimeout(resolve, ms);
    signal.addEventListener(
      "abort",
      () => {
        clearTimeout(temporizador);
        resolve();
      },
      { once: true },
    );
  });

const segundos = (desde: number) => Math.round((Date.now() - desde) / 100) / 10;

export function useApplyTracker() {
  const [state, setState] = useState<ApplyState>(IDLE);
  const control = useRef<AbortController | null>(null);
  useEffect(() => () => control.current?.abort(), []);

  /** `send` devuelve `true` si el servidor ya lo da por aplicado; `confirm` lo comprueba mientras tanto. */
  const track = useCallback(async (send: () => Promise<boolean>, confirm: () => Promise<boolean>) => {
    control.current?.abort();
    const ctl = new AbortController();
    control.current = ctl;
    const sentAt = Date.now();
    setState({ status: "pending", sentAt, elapsedS: null });
    try {
      let hecho = await send();
      while (!ctl.signal.aborted && !hecho && Date.now() - sentAt <= GIVE_UP_MS) {
        await sleep(POLL_MS, ctl.signal);
        if (ctl.signal.aborted) return;
        // Una lectura fallida no anula el envío: se vuelve a intentar hasta el plazo.
        hecho = await confirm().catch(() => false);
      }
      if (ctl.signal.aborted) return;
      setState(
        hecho
          ? { status: "applied", sentAt, elapsedS: segundos(sentAt) }
          : { status: "timeout", sentAt, elapsedS: null },
      );
    } catch {
      if (!ctl.signal.aborted) setState({ status: "error", sentAt, elapsedS: null });
    }
  }, []);

  const reset = useCallback(() => {
    control.current?.abort();
    setState(IDLE);
  }, []);

  return { state, track, reset, busy: state.status === "pending" };
}
