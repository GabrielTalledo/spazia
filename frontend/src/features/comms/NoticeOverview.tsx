// Columna lateral de «Avisos» cuando no hay nada abierto: cuántos hay en cada estado, el último publicado tal como se lee
// y cómo llegó (FE-29, FE-35). Base: cifras de `DeliveryPanel` y filas de avisos del inicio (DLT-029).
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import type { Notice } from "./api";
import { DeliveryPanel } from "./DeliveryPanel";
import { formatInstant, KIND_LABEL, noticeState, STATE_TONE } from "./model";
import { Box } from "./parts";

const STATES = ["active", "draft", "pending_approval", "expired", "archived"] as const;

export function NoticeOverview({
  notices,
  now,
  onOpen,
}: {
  notices: Notice[];
  now: number;
  onOpen: (n: Notice) => void;
}) {
  const ultimo = notices
    .filter((n) => n.status === "published")
    .sort((a, b) => (b.published_at ?? "").localeCompare(a.published_at ?? ""))[0];
  const estado = ultimo ? noticeState(ultimo, now) : null;
  return (
    <div className="flex min-w-0 flex-col gap-(--gap)">
      <Box title={t("comms.overview.title")}>
        <dl className="grid grid-cols-2 gap-1 sm:grid-cols-5">
          {STATES.map((e) => (
            <div key={e} className="flex flex-col-reverse justify-end rounded-control bg-sunken px-2 py-1">
              <dt className="text-xs text-fg-2">{t(`comms.state.${e}`)}</dt>
              <dd className="num text-base font-semibold text-fg">
                {notices.filter((n) => noticeState(n, now) === e).length}
              </dd>
            </div>
          ))}
        </dl>
      </Box>
      {ultimo ? <DeliveryPanel notice={ultimo} /> : null}
      <Box title={t("comms.overview.latest")} className="flex-1">
        {ultimo && estado ? (
          <>
            <p className="flex flex-wrap items-center gap-2 text-xs text-fg-2">
              <Badge tone={STATE_TONE[estado]}>{t(`comms.state.${estado}`)}</Badge>
              {t(KIND_LABEL[ultimo.kind])}
              {ultimo.published_at ? <span className="num">{formatInstant(ultimo.published_at)}</span> : null}
            </p>
            <h3 className="text-sm font-semibold text-fg">{ultimo.title}</h3>
            <p className="max-h-72 overflow-y-auto text-sm whitespace-pre-line text-fg">{ultimo.body}</p>
            <Button variant="outline" className="mt-auto self-end" onClick={() => onOpen(ultimo)}>
              {t("comms.overview.open")}
            </Button>
          </>
        ) : (
          <div>
            <p className="text-sm font-medium text-fg">{t("comms.overview.none")}</p>
            <p className="text-xs text-fg-2">{t("comms.overview.noneHint")}</p>
          </div>
        )}
      </Box>
    </div>
  );
}
