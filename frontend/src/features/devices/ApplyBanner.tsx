// Resultado de aplicar un cambio en el nodo: pendiente (con reloj), aplicado, sin confirmar o con error.
// Importado de `nodos/components/ApplyBanner.tsx` del MVP: sin librería de animación (entrada solo con opacity y transform),
// tonos semánticos de los tokens y textos del catálogo; el reloj vive en una hoja para no repintar la vista.
import { CircleCheck, Hourglass, Loader2, TriangleAlert, X } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useNow } from "./hooks";
import type { ApplyState } from "./useApplyTracker";

const TONO = {
  pending: "bg-warn-bg text-warn-fg",
  applied: "bg-ok-bg text-ok-fg",
  timeout: "bg-nodata-bg text-nodata-fg",
  error: "bg-critical-bg text-critical-fg",
} as const;
const ICONO = { pending: Loader2, applied: CircleCheck, timeout: Hourglass, error: TriangleAlert } as const;

function Pendiente({ sentAt }: { sentAt: number }) {
  const ahora = useNow(1000);
  return <>{t("fleetOps.apply.pendingBody", { s: Math.max(0, Math.round((ahora - sentAt) / 1000)) })}</>;
}

export function ApplyBanner({ state, onDismiss }: { state: ApplyState; onDismiss: () => void }) {
  if (state.status === "idle") return <p role="status" className="sr-only" />;
  const Icono = ICONO[state.status];
  const cuerpo =
    state.status === "pending" ? (
      <Pendiente sentAt={state.sentAt ?? 0} />
    ) : state.status === "applied" ? (
      t("fleetOps.apply.appliedBody", { s: state.elapsedS ?? 0 })
    ) : (
      t(state.status === "timeout" ? "fleetOps.apply.timeoutBody" : "fleetOps.apply.errorBody")
    );
  return (
    <div
      key={state.status}
      role={state.status === "error" ? "alert" : "status"}
      className={cn(
        "flex items-start gap-2 rounded-control px-2 py-1.5 text-sm transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:-translate-y-1 starting:opacity-0",
        TONO[state.status],
      )}
    >
      <Icono
        size={16}
        aria-hidden="true"
        className={cn("mt-0.5 shrink-0", state.status === "pending" && "animate-spin motion-reduce:animate-none")}
      />
      <div className="min-w-0 flex-1">
        <p className="font-semibold">{t(`fleetOps.apply.${state.status}Title`)}</p>
        <p className="num">{cuerpo}</p>
      </div>
      {state.status !== "pending" ? (
        <Button variant="ghost" size="icon" onClick={onDismiss} aria-label={t("fleetOps.apply.dismiss")}>
          <X size={14} aria-hidden="true" />
        </Button>
      ) : null}
    </div>
  );
}
