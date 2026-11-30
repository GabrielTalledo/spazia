// Vista «Avisos» (/notices, SPEC-004 §2.9): centro de notificaciones (FE-36) con preferencias de canal (FE-30) y, para
// operador y administrador, destinatarios por espacio (FE-108) y textos de consejos (FE-109); el admin ve el correo del día.
// Pestaña y espacio viven en la URL. Base: NotificationCenter del MVP (pestañas, contador, lectura masiva), DLT-029.
import { BellOff, MailCheck } from "lucide-react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { useRef, type KeyboardEvent } from "react";
import { useSearchParams } from "react-router";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { registerMessages, t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { alertsMessages } from "../alerts/messages";
import { RecommendationTextsPanel } from "../recommendations/texts/RecommendationTextsPanel";
import { NativeSelect } from "../spaces/NativeSelect";
import { BudgetCard } from "./BudgetCard";
import { Inbox } from "./Inbox";
import { notificationsMessages } from "./messages";
import { Module } from "./parts";
import { RecipientRules } from "./RecipientRules";

registerMessages(notificationsMessages);
registerMessages(alertsMessages);

type Tab = "inbox" | "rules" | "texts";
const LABEL: Record<Tab, Key> = { inbox: "notif.tab.inbox", rules: "notif.tab.rules", texts: "notif.tab.texts" };

export default function NotificationsView() {
  const me = useMe();
  const gestiona = me.role !== "user";
  const tabs: Tab[] = gestiona ? ["inbox", "rules", "texts"] : ["inbox"];
  const [params, setParams] = useSearchParams();
  const pedida = params.get("tab") as Tab | null;
  const tab: Tab = pedida && tabs.includes(pedida) ? pedida : "inbox";
  const refs = useRef<Partial<Record<Tab, HTMLButtonElement | null>>>({});
  const { espacios, status } = useSpaces();
  const slugOf = (id: string) => espacios.find((e) => e.space_id === id)?.slug;
  const nameOf = (id: string) => espacios.find((e) => e.space_id === id)?.name;
  const espacio = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;

  const poner = (k: string, v: string | null) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (v === null) n.delete(k);
        else n.set(k, v);
        return n;
      },
      { replace: true },
    );
  const irA = (d: Tab) => {
    poner("tab", d === "inbox" ? null : d);
    refs.current[d]?.focus();
  };
  const teclado = (e: KeyboardEvent, i: number) => {
    const paso = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (paso === undefined) return;
    e.preventDefault();
    irA(tabs[(i + paso + tabs.length) % tabs.length]);
  };

  return (
    <section className={cn("flex min-h-0 flex-col gap-(--gap) pb-(--gap)", tab === "inbox" && "lg:h-full")}>
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <h1 className="text-title font-semibold text-fg">{t("route.notices")}</h1>
          <p className="text-sm text-fg-2">{t("notif.hint")}</p>
        </div>
        {tab !== "inbox" && espacios.length > 1 ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("notif.space.label")}
            <NativeSelect
              className="w-56"
              value={espacio?.slug ?? ""}
              onChange={(e) => poner(SPACE_PARAM, e.target.value)}
            >
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : null}
      </header>
      {tabs.length > 1 ? (
        <div
          role="tablist"
          aria-label={t("notif.tabs.label")}
          className="flex gap-1 overflow-x-auto border-b border-border"
        >
          {tabs.map((id, i) => (
            <button
              key={id}
              ref={(el) => {
                refs.current[id] = el;
              }}
              type="button"
              role="tab"
              id={`nt-tab-${id}`}
              aria-selected={tab === id}
              aria-controls="nt-panel"
              tabIndex={tab === id ? 0 : -1}
              onClick={() => irA(id)}
              onKeyDown={(e) => teclado(e, i)}
              className={cn(
                "h-(--control-h) shrink-0 border-b-2 px-3 text-base whitespace-nowrap transition-colors duration-(--dur-fast) ease-spazia",
                tab === id ? "border-accent font-medium text-fg" : "border-transparent text-fg-2 hover:text-fg",
              )}
            >
              {t(LABEL[id])}
            </button>
          ))}
        </div>
      ) : null}
      <div
        role={tabs.length > 1 ? "tabpanel" : undefined}
        id="nt-panel"
        aria-labelledby={tabs.length > 1 ? `nt-tab-${tab}` : undefined}
        className={cn("min-w-0", tab === "inbox" && "lg:flex lg:min-h-0 lg:flex-1 lg:flex-col")}
      >
        {tab === "inbox" ? (
          <Inbox
            role={me.role}
            slugOf={slugOf}
            nameOf={nameOf}
            aside={
              <>
                {/* El botón va bajo el texto: al lado, la columna de 360 px partía el texto en líneas muy cortas (H5). */}
                <Module
                  title={t("notif.channel.title")}
                  hint={t("notif.channel.moved")}
                  icon={MailCheck}
                  className="shrink-0"
                >
                  <Button asChild variant="outline" className="self-start">
                    <Link to="/profile">{t("notif.channel.go")}</Link>
                  </Button>
                </Module>
                {me.role === "admin" ? <BudgetCard /> : null}
              </>
            }
          />
        ) : status === "pending" ? (
          <Skeleton className="h-48" />
        ) : !espacio ? (
          <EmptyState icon={BellOff} title={t("notif.space.none")} />
        ) : tab === "rules" ? (
          <RecipientRules key={espacio.space_id} spaceId={espacio.space_id} isAdmin={me.role === "admin"} />
        ) : (
          <RecommendationTextsPanel key={espacio.space_id} spaceId={espacio.space_id} />
        )}
      </div>
    </section>
  );
}
