// Campana de la cabecera (FE-36, SPEC-004 §2.9 «centro de avisos con contador»): enlaza a /notices y anuncia cuántos
// avisos siguen sin leer. Comparte la caché de la bandeja, así que la lectura optimista se refleja aquí al instante.
import { useQueryClient } from "@tanstack/react-query";
import { Bell } from "lucide-react";
import { Link, useLocation } from "react-router";
import { Button } from "../../components/ui/Button";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useLiveEvent } from "../../live/LiveProvider";
import { nkeys, useInbox } from "./hooks";
import { notificationsMessages } from "./messages";
import { unreadCount } from "./model";

registerMessages(notificationsMessages);

export function NoticeBell() {
  const qc = useQueryClient();
  const { pathname } = useLocation();
  const q = useInbox(true);
  useLiveEvent("alert", () => void qc.invalidateQueries({ queryKey: nkeys.inbox }));
  const primera = q.data?.pages[0];
  const n = primera ? unreadCount(primera.items) : 0;
  const mas = Boolean(primera?.next_cursor);
  const cifra = mas ? t("notif.bell.more", { n }) : String(n);
  const nombre = n ? t("notif.bell.label", { n: cifra }) : t("notif.bell.none");
  return (
    <Button
      asChild
      variant="ghost"
      size="icon"
      className={cn("relative", pathname === "/notices" && "bg-accent-soft text-accent")}
    >
      <Link to="/notices" aria-label={nombre} aria-current={pathname === "/notices" ? "page" : undefined}>
        <Bell size={16} aria-hidden="true" />
        {n ? (
          <span
            aria-hidden="true"
            className="num absolute -top-0.5 -right-0.5 inline-flex h-4 min-w-4 items-center justify-center rounded-full bg-accent px-1 text-[10px] leading-none font-semibold text-on-accent transition-[opacity,transform] duration-(--dur-fast) ease-spazia starting:scale-50 starting:opacity-0 motion-reduce:transition-none"
          >
            {cifra}
          </span>
        ) : null}
      </Link>
    </Button>
  );
}
