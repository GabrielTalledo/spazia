// Vista «Salud y respaldo» del administrador (/admin/backup, FE-92, FE-97): servicio y respaldo lado a lado, con sondeo suave.
// Base: EstadoBoard del MVP (tarjetas con veredicto y criterio visible), DLT-029; solo el administrador la ve.
import { RefreshCw, ShieldOff, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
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

export default function HealthView() {
  const me = useMe();
  const salud = useHealth();
  const respaldo = useBackups();
  if (me.role !== "admin")
    return <EmptyState icon={ShieldOff} title={t("ops.denied.title")} hint={t("ops.denied.hint")} />;

  const prohibido = [salud.error, respaldo.error].some((e) => e instanceof ApiError && e.status === 403);
  if (prohibido) return <EmptyState icon={ShieldOff} title={t("ops.denied.title")} hint={t("ops.denied.hint")} />;
  const caida = salud.status === "error" && respaldo.status === "error";
  const actualizando = salud.isFetching || respaldo.isFetching;
  const refrescar = () => void Promise.all([salud.refetch(), respaldo.refetch()]);

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <h1 className="text-title font-semibold text-fg">{t("ops.title")}</h1>
          <p className="text-sm text-fg-2">{t("ops.hint")}</p>
        </div>
        {salud.dataUpdatedAt ? (
          <span className="num text-xs text-fg-3" role="status">
            {t("ops.updated", { time: hora.format(new Date(salud.dataUpdatedAt)) })}
          </span>
        ) : null}
        <Button variant="outline" onClick={refrescar} disabled={actualizando}>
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
      ) : (
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1.15fr)_minmax(0,1fr)]">
          <ServiceSection data={salud.data} failed={salud.status === "error"} />
          <BackupSection data={respaldo.data} failed={respaldo.status === "error"} />
        </div>
      )}
    </section>
  );
}
