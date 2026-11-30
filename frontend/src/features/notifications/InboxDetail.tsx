// Detalle lateral de un aviso (FE-36): tipo, etapa, cuerpo, espacio, hora y enlace al objeto de origen según el rol.
import { ArrowRight, MailOpen, X } from "lucide-react";
import { useEffect, useRef } from "react";
import { Link } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import type { Notification } from "./api";
import { KIND, STAGE, originOf } from "./model";
import { FallbackIcon, KIND_ICON } from "./parts";
import { formatDateTime, localizeTimes } from "../../lib/datetime";

export function InboxDetail({
  n,
  role,
  slugOf,
  spaceName,
  onClose,
}: {
  n: Notification | null;
  role: "user" | "operator" | "admin";
  slugOf: (id: string) => string | undefined;
  spaceName?: string;
  onClose: () => void;
}) {
  const titulo = useRef<HTMLHeadingElement>(null);
  const id = n?.notification_id;
  useEffect(() => {
    if (id) titulo.current?.focus({ preventScroll: true });
  }, [id]);

  if (!n) {
    return (
      <aside
        aria-label={t("notif.detail.label")}
        className="flex min-h-40 flex-col items-center justify-center gap-2 rounded-card border border-dashed border-border p-(--pad-card) text-center text-sm text-fg-3 max-lg:hidden lg:flex-1"
      >
        <MailOpen size={20} aria-hidden="true" />
        {t("notif.detail.empty")}
      </aside>
    );
  }
  const Icono = KIND_ICON[n.source_kind] ?? FallbackIcon;
  const origen = originOf(n, role, slugOf);
  return (
    <aside
      key={n.notification_id}
      aria-label={t("notif.detail.label")}
      className="flex min-w-0 transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-x-2 starting:opacity-0 motion-reduce:transition-none flex-col gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card lg:min-h-40 lg:flex-1 lg:overflow-y-auto"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Icono size={14} aria-hidden="true" />
        </span>
        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-1">
          <Badge tone="outline" dot={false}>
            {t(KIND[n.source_kind])}
          </Badge>
          {n.stage ? <Badge tone={n.stage === "escalation" ? "warn" : "accent"}>{t(STAGE[n.stage])}</Badge> : null}
        </div>
        <Button variant="ghost" size="icon" onClick={onClose} aria-label={t("notif.detail.close")}>
          <X size={14} aria-hidden="true" />
        </Button>
      </div>
      <h2 ref={titulo} tabIndex={-1} className="text-base font-semibold text-fg outline-none">
        {localizeTimes(n.title)}
      </h2>
      {n.body ? <p className="text-sm whitespace-pre-line text-fg-2">{localizeTimes(n.body)}</p> : null}
      <div className="grid gap-1 text-xs text-fg-2">
        {spaceName ? <p>{t("notif.detail.space", { name: spaceName })}</p> : null}
        <p className="num">{t("notif.detail.received", { time: formatDateTime(n.created_at, { year: "always" }) })}</p>
      </div>
      {origen ? (
        <Button asChild>
          <Link to={origen.path}>
            {t(origen.label)}
            <ArrowRight size={14} aria-hidden="true" />
          </Link>
        </Button>
      ) : (
        <p className="text-xs text-fg-3">{t("notif.detail.noOrigin")}</p>
      )}
    </aside>
  );
}
