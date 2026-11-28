// Historial de avisos: tabla densa en pantallas anchas y filas apiladas en móvil (FE-29, FE-35).
import { Mail } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { Notice } from "./api";
import { formatInstant, KIND_LABEL, noticeState, STATE_TONE } from "./model";

function reachText(n: Notice): string {
  if (n.status === "draft") return t("comms.reach.draft");
  const d = n.delivery;
  if (!n.audience || !d) return t("comms.reach.board");
  return t("comms.reach.read", { read: d.platform_read, total: d.recipients });
}

const COLUMNS = ["comms.col.notice", "comms.col.state", "comms.col.until", "comms.col.reach"] as const;

export function NoticeList({
  notices,
  now,
  selected,
  onOpen,
}: {
  notices: Notice[];
  now: number;
  selected?: string;
  onOpen: (n: Notice) => void;
}) {
  return (
    <table className="w-full text-sm max-md:block">
      <thead className="text-left text-xs text-fg-3 max-md:sr-only">
        <tr className="border-b border-border">
          {COLUMNS.map((k) => (
            <th key={k} scope="col" className="px-1 py-1 font-medium">
              {t(k)}
            </th>
          ))}
        </tr>
      </thead>
      <tbody className="max-md:block">
        {notices.map((n) => {
          const estado = noticeState(n, now);
          return (
            <tr
              key={n.notice_id}
              className={cn(
                "border-b border-border last:border-0 hover:bg-hover max-md:flex max-md:flex-wrap max-md:items-center max-md:gap-x-3 max-md:py-1.5",
                selected === n.notice_id && "bg-accent-soft hover:bg-accent-soft",
              )}
            >
              <th scope="row" className="w-1/2 px-1 py-1.5 text-left font-normal max-md:w-full">
                <button
                  type="button"
                  aria-current={selected === n.notice_id || undefined}
                  onClick={() => onOpen(n)}
                  className="block max-w-full rounded-control text-left font-medium text-fg underline-offset-2 hover:underline"
                >
                  {n.title}
                </button>
                <span className="flex flex-wrap items-center gap-x-1.5 text-xs text-fg-2">
                  {t(KIND_LABEL[n.kind])}
                  {n.origin && n.origin !== "manual" ? <span>{`· ${t(`comms.origin.${n.origin}`)}`}</span> : null}
                  {n.send_email ? <Mail size={12} role="img" aria-label={t("comms.form.email")} /> : null}
                </span>
              </th>
              <td className="px-1 py-1.5">
                <Badge tone={STATE_TONE[estado]}>{t(`comms.state.${estado}`)}</Badge>
              </td>
              <td className="num px-1 py-1.5 text-fg-2">
                {n.expires_at ? formatInstant(n.expires_at) : t("comms.until.open")}
              </td>
              <td className="num px-1 py-1.5 text-fg-2">{reachText(n)}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
