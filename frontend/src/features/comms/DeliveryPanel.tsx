// Métricas de entrega de un aviso publicado; lo que el proveedor no informa se muestra como «Sin dato» (FE-35).
import { t, type Key } from "../../i18n";
import type { DeliveryStats, Notice } from "./api";
import { Box } from "./parts";

const FIELDS: [keyof DeliveryStats, Key][] = [
  ["recipients", "comms.delivery.recipients"],
  ["platform_delivered", "comms.delivery.delivered"],
  ["platform_read", "comms.delivery.read"],
  ["email_sent", "comms.delivery.sent"],
  ["email_pending", "comms.delivery.pending"],
  ["email_failed", "comms.delivery.failed"],
  ["email_bounced", "comms.delivery.bounced"],
  ["email_skipped", "comms.delivery.skipped"],
];

export function DeliveryPanel({ notice }: { notice: Notice }) {
  const d = notice.delivery;
  const porcentaje = d && d.recipients > 0 ? Math.round((d.platform_read / d.recipients) * 100) : null;
  return (
    <Box title={t("comms.delivery.title")}>
      {!d || !notice.audience ? (
        <p className="text-sm text-fg-2">{t("comms.delivery.board")}</p>
      ) : (
        <>
          {porcentaje !== null ? (
            <div className="grid gap-1">
              <p className="flex justify-between text-xs text-fg-2">
                <span>{t("comms.delivery.readRate")}</span>
                <span className="num font-medium text-fg">{`${porcentaje} %`}</span>
              </p>
              <div aria-hidden="true" className="h-1.5 overflow-hidden rounded-full bg-sunken">
                <div
                  className="motion-fade h-full origin-left bg-accent"
                  style={{ transform: `scaleX(${porcentaje / 100})` }}
                />
              </div>
            </div>
          ) : null}
          <dl className="grid grid-cols-2 gap-1 sm:grid-cols-4">
            {FIELDS.map(([campo, clave]) => (
              <div key={campo} className="flex flex-col-reverse justify-end rounded-control bg-sunken px-2 py-1">
                <dt className="text-xs text-fg-2">{t(clave)}</dt>
                <dd className="num text-base font-semibold text-fg">{d[campo] ?? t("comms.delivery.noData")}</dd>
              </div>
            ))}
          </dl>
        </>
      )}
    </Box>
  );
}
