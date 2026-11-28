// Avisos vigentes del inicio: los vencidos desaparecen sin intervención, también con la pantalla abierta (FE-99, FE-28).
import { Megaphone } from "lucide-react";
import { Badge, type BadgeTone } from "../../components/ui/Badge";
import { t, type Key } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Module } from "../notifications/parts";
import { useMyNotices, type MyNotice } from "./api";
import { Empty, Failed, Loading, ModuleLink } from "./parts";

const KIND: Record<MyNotice["kind"], { label: Key; tone: BadgeTone }> = {
  info: { label: "home.kind.info", tone: "accent" },
  closure: { label: "home.kind.closure", tone: "critical" },
  maintenance: { label: "home.kind.maintenance", tone: "warn" },
  event: { label: "home.kind.event", tone: "ok" },
};
const UNTIL = new Intl.DateTimeFormat("es-PE", { timeZone: "America/Lima", day: "numeric", month: "short" });

function Item({ notice }: { notice: MyNotice }) {
  return (
    <li className="border-b border-border py-1.5 last:border-0">
      <details className="group">
        <summary className="flex cursor-pointer flex-wrap items-center gap-x-2 gap-y-0.5 rounded-control hover:bg-hover">
          <Badge tone={KIND[notice.kind].tone}>{t(KIND[notice.kind].label)}</Badge>
          <span className="min-w-0 flex-1 text-sm font-medium text-fg max-sm:order-first max-sm:basis-full">
            {notice.title}
          </span>
          <span className="text-xs text-fg-2">
            {notice.space_name}
            {notice.expires_at
              ? ` · ${t("home.notices.until", { date: UNTIL.format(new Date(notice.expires_at)) })}`
              : ""}
          </span>
          <span className="text-xs font-medium text-accent group-open:hidden">{t("home.notices.more")}</span>
        </summary>
        <p className="motion-fade pt-1 text-sm whitespace-pre-line text-fg starting:opacity-0">{notice.body}</p>
      </details>
    </li>
  );
}

export function NoticesModule() {
  const avisos = useMyNotices();
  const ahora = useNow();
  const vigentes = (avisos.data?.items ?? []).filter((n) => !n.expires_at || Date.parse(n.expires_at) > ahora);
  return (
    <Module
      title={t("home.notices")}
      icon={Megaphone}
      action={<ModuleLink to="/notices">{t("home.notices.all")}</ModuleLink>}
    >
      {avisos.status === "pending" ? (
        <Loading />
      ) : avisos.status === "error" ? (
        <Failed text={t("home.notices.error")} onRetry={() => void avisos.refetch()} />
      ) : vigentes.length === 0 ? (
        <Empty title={t("home.notices.empty")} hint={t("home.notices.emptyHint")} />
      ) : (
        <ul className="max-h-72 overflow-y-auto px-0.5">
          {vigentes.map((n) => (
            <Item key={n.notice_id} notice={n} />
          ))}
        </ul>
      )}
    </Module>
  );
}
