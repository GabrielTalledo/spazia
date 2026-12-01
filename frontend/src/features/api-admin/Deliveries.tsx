// Entregas de un webhook (FE-88, SPEC-022 R12, R18): estado, intentos de 4, última respuesta y duración, próximo intento y reenvío
// de las terminadas con el mismo identificador de evento. Base: RolloutHistory de modelos (lista paginada con «ver más»).
import { useQueryClient } from "@tanstack/react-query";
import { RotateCcw, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { Toast } from "../notifications/parts";
import { redeliver, type WebhookDelivery } from "./api";
import { formatWhen } from "./format";
import { ikeys, useDeliveries } from "./hooks";
import { tx } from "./messages";
import { DELIVERY_KEY, DELIVERY_TONE, actionError, canResend, eventKey, lastDuration, lastResult } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
const COLUMNS = ["event", "state", "attempts", "result", "duration", "when"] as const;

function cuando(d: WebhookDelivery): string {
  if (d.state === "delivered" && d.delivered_at) return t("apiadm.dl.at", { when: formatWhen(d.delivered_at) });
  if (d.next_attempt_at) return t("apiadm.dl.next", { when: formatWhen(d.next_attempt_at) });
  return t("apiadm.dl.createdAt", { when: formatWhen(d.created_at) });
}

function Fila({ d, onResend, busy }: { d: WebhookDelivery; onResend: () => void; busy: boolean }) {
  const resultado = lastResult(d);
  const evento = t(eventKey(d.event_type));
  const duracion = lastDuration(d);
  return (
    <tr className="h-9 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none">
      <th scope="row" className={cn(TD, "text-left font-normal")}>
        <span className="inline-flex items-center gap-1.5">
          {evento}
          {d.redelivery_of ? (
            <Badge tone="outline" dot={false}>
              {t("apiadm.dl.copyOf")}
            </Badge>
          ) : null}
        </span>
      </th>
      <td className={TD}>
        <Badge tone={DELIVERY_TONE[d.state]}>{t(DELIVERY_KEY[d.state])}</Badge>
      </td>
      <td className={cn(TD, "num text-fg-2")}>{t("apiadm.dl.attempts", { n: d.attempts })}</td>
      <td className={cn(TD, d.last_error ? "text-critical-fg" : "text-fg-2")}>
        {resultado ? t(resultado.key, resultado.code ? { code: resultado.code } : undefined) : "—"}
      </td>
      <td className={cn(TD, "num text-fg-2")}>{duracion === null ? "—" : tx("apiadm.dl.ms", { ms: duracion })}</td>
      <td className={cn(TD, "num text-fg-2")}>{cuando(d)}</td>
      <td className={cn(TD, "w-0 text-right")}>
        {canResend(d) ? (
          <Button
            variant="ghost"
            className="h-7 px-2 text-sm"
            disabled={busy}
            aria-label={t("apiadm.dl.resendLabel", { event: evento, when: formatWhen(d.created_at) })}
            onClick={onResend}
          >
            <RotateCcw size={13} aria-hidden="true" />
            {t("apiadm.dl.resend")}
          </Button>
        ) : null}
      </td>
    </tr>
  );
}

export function Deliveries({ space, hook }: { space: string; hook: string }) {
  const cliente = useQueryClient();
  const consulta = useDeliveries(space, hook);
  const [enviando, setEnviando] = useState<string | null>(null);
  const [aviso, setAviso] = useState<{ key: Key; error?: boolean } | null>(null);

  const reenviar = async (d: WebhookDelivery) => {
    setEnviando(d.webhook_delivery_id);
    setAviso(null);
    try {
      await redeliver(space, hook, d.webhook_delivery_id);
      setAviso({ key: "apiadm.dl.resent" });
    } catch (e) {
      setAviso({ key: actionError(e, "apiadm.err.resendBusy"), error: true });
    } finally {
      setEnviando(null);
      await cliente.invalidateQueries({ queryKey: ikeys.deliveries(space, hook) });
    }
  };

  if (consulta.status === "pending") return <Skeleton className="h-40" />;
  if (consulta.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("apiadm.dl.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
      />
    );
  const entregas = consulta.data.pages.flatMap((p) => p.items);
  return (
    <div className="grid gap-2">
      <Toast text={aviso ? t(aviso.key) : null} error={aviso?.error} collapse />
      {entregas.length === 0 ? (
        <p className="rounded-inner border border-dashed border-border px-2 py-3 text-center text-sm text-fg-3">
          <span className="block font-medium text-fg-2">{t("apiadm.dl.empty")}</span>
          {t("apiadm.dl.emptyHint")}
        </p>
      ) : (
        <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("apiadm.dl.title")}>
          <table className="w-full border-collapse">
            <caption className="sr-only">{t("apiadm.dl.title")}</caption>
            <thead className="border-b border-border bg-sunken">
              <tr>
                {COLUMNS.map((c) => (
                  <th key={c} scope="col" className={TH}>
                    {c === "duration" ? tx("apiadm.dl.col.duration") : t(`apiadm.dl.col.${c}`)}
                  </th>
                ))}
                <td className={TH} />
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {entregas.map((d) => (
                <Fila key={d.webhook_delivery_id} d={d} busy={enviando !== null} onResend={() => void reenviar(d)} />
              ))}
            </tbody>
          </table>
        </div>
      )}
      {consulta.hasNextPage ? (
        <Button
          variant="outline"
          className="justify-self-start"
          disabled={consulta.isFetchingNextPage}
          onClick={() => void consulta.fetchNextPage()}
        >
          {t("apiadm.dl.more")}
        </Button>
      ) : null}
    </div>
  );
}
