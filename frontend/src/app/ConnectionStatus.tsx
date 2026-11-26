// Estado de conexión de la cabecera (SPEC-008 R10): en vivo, sondeo o sin conexión; punto fijo y palabra, nunca solo color.
import { t, type MessageKey } from "../i18n";
import { cn } from "../lib/cn";
import { useLiveMode } from "../live/LiveProvider";
import type { LiveMode } from "../live/stream";

const ETIQUETA: Record<LiveMode, MessageKey> = {
  connecting: "shell.connecting",
  live: "shell.live",
  polling: "shell.polling",
  offline: "shell.disconnected",
};
const PUNTO: Record<LiveMode, string> = {
  connecting: "bg-nodata",
  live: "bg-ok",
  polling: "bg-warn",
  offline: "bg-critical",
};

export function ConnectionStatus() {
  const modo = useLiveMode();
  return (
    <span role="status" className="flex items-center gap-1 text-sm text-fg-2">
      <span aria-hidden="true" className={cn("size-2 shrink-0 rounded-full", PUNTO[modo])} />
      <span className="max-sm:sr-only">{t(ETIQUETA[modo])}</span>
    </span>
  );
}

/** Aviso superior único (IUI-F0-07): solo aparece sin conexión y recuerda que los datos conservan su edad. */
export function TopNotice() {
  const modo = useLiveMode();
  if (modo !== "offline") return null;
  return (
    <p role="alert" className="shrink-0 border-b border-border bg-warn-bg px-3 py-1 text-sm text-warn-fg">
      {t("shell.offline")}
    </p>
  );
}
