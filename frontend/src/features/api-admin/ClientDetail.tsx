// Ficha de una clave (FE-87, SPEC-022 R9, R19): alcance por espacio, permisos, cuota, uso por hora de las últimas 24 h y
// revocación con confirmación y segundo factor. Base: VersionSummary de modelos (ficha con hechos y acción principal).
import { useQueryClient } from "@tanstack/react-query";
import { Ban, TriangleAlert } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { revokeClient, type ApiClient } from "./api";
import { formatHour, formatInt, formatWhen } from "./format";
import { ikeys, useUsage } from "./hooks";
import { SCOPES, actionError, hourlySeries, type HourBucket } from "./model";
import { ConfirmDialog, Fact } from "./parts";

function UsageChart({ series }: { series: HourBucket[] }) {
  const total = series.reduce((n, b) => n + b.requests, 0);
  const rechazadas = series.reduce((n, b) => n + b.throttled, 0);
  const tope = Math.max(1, ...series.map((b) => b.requests));
  const pico = series.reduce((a, b) => (b.requests > a.requests ? b : a), series[0]);
  return (
    <div className="grid gap-2">
      <dl className="grid grid-cols-3 gap-2">
        <Fact label={t("apiadm.usage.total")}>
          <span className="num font-semibold">{formatInt(total)}</span>
        </Fact>
        <Fact label={t("apiadm.usage.throttled")}>
          <span className={rechazadas > 0 ? "num font-semibold text-warn-fg" : "num font-semibold"}>
            {formatInt(rechazadas)}
          </span>
        </Fact>
        <Fact label={t("apiadm.usage.peak")}>
          <span className="num">{total > 0 ? formatHour(pico.hour) : "—"}</span>
        </Fact>
      </dl>
      {total === 0 ? (
        <p className="rounded-inner border border-dashed border-border px-2 py-3 text-center text-sm text-fg-3">
          {t("apiadm.usage.none")}
        </p>
      ) : (
        <>
          <div
            role="img"
            aria-label={t("apiadm.usage.chart", { total: formatInt(total), throttled: formatInt(rechazadas) })}
            className="flex h-24 items-end gap-px rounded-inner border border-border bg-sunken px-1 pt-2"
          >
            {series.map((b) => (
              <div
                key={b.hour.getTime()}
                title={t("apiadm.usage.bar", { hour: formatHour(b.hour), n: b.requests, r: b.throttled })}
                className="flex h-full min-w-0 flex-1 origin-bottom scale-y-100 flex-col justify-end transition-transform duration-(--dur-slow) ease-spazia starting:scale-y-0 motion-reduce:transition-none"
              >
                <div className="bg-warn" style={{ height: `${(b.throttled / tope) * 100}%` }} />
                <div
                  className="rounded-t-[2px] bg-(--series-1)"
                  style={{ height: `${((b.requests - b.throttled) / tope) * 100}%` }}
                />
              </div>
            ))}
          </div>
          <div className="flex items-center justify-between text-xs text-fg-3">
            <span className="num">{formatHour(series[0].hour)}</span>
            <span className="flex items-center gap-3">
              <span className="inline-flex items-center gap-1">
                <span aria-hidden="true" className="size-2 rounded-full bg-(--series-1)" />
                {t("apiadm.usage.legendOk")}
              </span>
              <span className="inline-flex items-center gap-1">
                <span aria-hidden="true" className="size-2 rounded-full bg-warn" />
                {t("apiadm.usage.legendLimit")}
              </span>
            </span>
            <span className="num">{formatHour(series[series.length - 1].hour)}</span>
          </div>
        </>
      )}
    </div>
  );
}

function Usage({ id }: { id: string }) {
  const uso = useUsage(id);
  if (uso.status === "pending") return <Skeleton className="h-36" />;
  if (uso.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("apiadm.usage.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void uso.refetch()}>{t("state.retry")}</Button>}
      />
    );
  return <UsageChart series={hourlySeries(uso.data.buckets, new Date(uso.data.to))} />;
}

interface Props {
  client: ApiClient;
  spaces: SpaceSummary[];
  run: <T>(accion: () => Promise<T>) => Promise<T>;
}

export function ClientDetail({ client, spaces, run }: Props) {
  const cliente = useQueryClient();
  const [confirmar, setConfirmar] = useState(false);
  const [aviso, setAviso] = useState<{ key: Key; error?: boolean } | null>(null);
  const [ocupado, setOcupado] = useState(false);
  const id = client.api_client_id ?? "";
  const revocada = client.status === "revoked";
  const nombre = (s: string) => spaces.find((e) => e.space_id === s)?.name ?? t("apiadm.spaceGone");

  const revocar = async () => {
    setOcupado(true);
    setAviso(null);
    try {
      await run(() => revokeClient(id));
      setAviso({ key: "apiadm.revoke.done" });
    } catch (e) {
      if (!(e instanceof TotpCancelled)) setAviso({ key: actionError(e), error: true });
    } finally {
      setOcupado(false);
      await cliente.invalidateQueries({ queryKey: ikeys.clients });
    }
  };

  return (
    <Module
      title={t("apiadm.usage.title", { name: client.name })}
      hint={t("apiadm.usage.hint")}
      icon={Ban}
      action={
        revocada ? (
          <Badge tone="nodata">{t("apiadm.key.revoked")}</Badge>
        ) : (
          <Button variant="outline" disabled={ocupado} onClick={() => setConfirmar(true)}>
            <Ban size={14} aria-hidden="true" />
            {t("apiadm.revoke")}
          </Button>
        )
      }
    >
      <Toast text={aviso ? t(aviso.key) : null} error={aviso?.error} collapse />
      <dl className="grid gap-x-3 gap-y-2 sm:grid-cols-2">
        <Fact label={t("apiadm.detail.spaces")}>
          <ul className="flex flex-wrap gap-1">
            {(client.space_ids ?? []).map((s) => (
              <li key={s}>
                <Badge tone="outline" dot={false}>
                  {nombre(s)}
                </Badge>
              </li>
            ))}
          </ul>
        </Fact>
        <Fact label={t("apiadm.detail.scopes")}>
          {SCOPES.filter((s) => client.scopes.includes(s.scope))
            .map((s) => t(s.label))
            .join(" · ")}
        </Fact>
        <Fact label={t("apiadm.col.quota")}>
          <span className="num">{t("apiadm.perMinute", { n: formatInt(client.quota_per_minute) })}</span>
        </Fact>
        <Fact label={t("apiadm.col.used")}>
          <span className="num">{formatWhen(client.last_used_at)}</span>
        </Fact>
        <Fact label={t("apiadm.detail.created")}>
          <span className="num">{formatWhen(client.created_at)}</span>
        </Fact>
        {revocada ? (
          <Fact label={t("apiadm.detail.revokedAt")}>
            <span className="num">{formatWhen(client.revoked_at)}</span>
          </Fact>
        ) : null}
      </dl>
      <Usage id={id} />
      <ConfirmDialog
        open={confirmar}
        title={t("apiadm.revoke.title", { name: client.name })}
        hint={t("apiadm.revoke.hint")}
        confirm={t("apiadm.revoke")}
        onConfirm={() => void revocar()}
        onClose={() => setConfirmar(false)}
      />
    </Module>
  );
}
