// Vista «Salud y respaldo» del administrador (/admin/backup, FE-92, FE-97): servicio y respaldo lado a lado, con sondeo suave.
// Base: EstadoBoard del MVP (tarjetas con veredicto y criterio visible), DLT-029; solo el administrador la ve.
import { RefreshCw, ShieldOff, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { useMe } from "../../app/useSession";
import { ApiError } from "../../api/http";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { BackupSection } from "./BackupSection";
import { useBackups, useHealth } from "./hooks";
import { opsMessages } from "./messages";
import { ServiceSection } from "./ServiceSection";

registerMessages(opsMessages);

const hora = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", second: "2-digit" });

/** Esqueleto con la rejilla de la vista cargada: seis indicadores, objetivos y alarmas; copias y ensayos. */
function HealthSkeleton() {
  return (
    <div
      role="status"
      aria-label={t("state.loading")}
      className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]"
    >
      <div className="grid content-start gap-(--gap)">
        <div className="grid grid-cols-2 gap-(--gap) lg:grid-cols-3">
          {Array.from({ length: 6 }, (_, i) => (
            <Skeleton key={i} className="h-24" />
          ))}
        </div>
        <Skeleton className="h-56" />
        <Skeleton className="h-40" />
      </div>
      <div className="grid content-start gap-(--gap)">
        <Skeleton className="h-48" />
        <Skeleton className="h-40" />
      </div>
    </div>
  );
}

export default function HealthView() {
  const me = useMe();
  const salud = useHealth();
  const respaldo = useBackups();
  if (me.role !== "admin")
    return <EmptyState icon={ShieldOff} title={t("ops.denied.title")} hint={t("ops.denied.hint")} />;

  const prohibido = [salud.error, respaldo.error].some((e) => e instanceof ApiError && e.status === 403);
  if (prohibido) return <EmptyState icon={ShieldOff} title={t("ops.denied.title")} hint={t("ops.denied.hint")} />;
  const caida = salud.status === "error" && respaldo.status === "error";
  // Hasta tener ambas lecturas se muestra un solo esqueleto con la forma final: así ninguna sección ya pintada se desplaza
  // cuando la otra termina de cargar (RNF-17, CLS ≤ 0,1).
  const cargando = salud.status === "pending" || respaldo.status === "pending";
  const actualizando = salud.isFetching || respaldo.isFetching;
  const refrescar = () => void Promise.all([salud.refetch(), respaldo.refetch()]);

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("ops.title")}</h1>
          <p className="text-sm text-fg-2">{t("ops.hint")}</p>
        </div>
        {/* Ancho fijo: la hora de la lectura llega tarde y no debe mover el título ni el botón (RNF-17). */}
        <span className="num w-full text-xs text-fg-3 sm:ml-auto sm:w-44 sm:text-right" role="status">
          {salud.dataUpdatedAt ? t("ops.updated", { time: hora.format(new Date(salud.dataUpdatedAt)) }) : null}
        </span>
        <Button variant="outline" className="max-sm:w-full" onClick={refrescar} disabled={actualizando}>
          <RefreshCw
            size={14}
            aria-hidden="true"
            className={cn(actualizando && "animate-spin motion-reduce:animate-none")}
          />
          {t("ops.refresh")}
        </Button>
      </header>
      {caida ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("ops.error.title")}
          hint={t("ops.error.hint")}
          action={<Button onClick={refrescar}>{t("ops.retry")}</Button>}
        />
      ) : cargando ? (
        <HealthSkeleton />
      ) : (
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
          <ServiceSection data={salud.data} failed={salud.status === "error"} />
          <BackupSection data={respaldo.data} failed={respaldo.status === "error"} />
        </div>
      )}
    </section>
  );
}
