// Vista «Comunicaciones» (/ops/comms): avisos, plantillas y parte diario del espacio elegido (FE-28, FE-29, FE-33, FE-35, FE-113).
// Base: cabecera con espacio y pestañas de Avisos (notifications); sin vista equivalente en el prototipo (DLT-029).
import { Megaphone } from "lucide-react";
import { useRef, type KeyboardEvent } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { cn } from "../../lib/cn";
import { NativeSelect } from "../spaces/NativeSelect";
import { DailyOpsTab } from "./DailyOpsTab";
import { NoticesTab } from "./NoticesTab";
import { TemplatesTab } from "./TemplatesTab";

registerMessages(commsMessages);

const TABS = ["notices", "templates", "daily"] as const;
type Tab = (typeof TABS)[number];
const LABEL: Record<Tab, Key> = {
  notices: "comms.tab.notices",
  templates: "comms.tab.templates",
  daily: "comms.tab.daily",
};
const PANEL = { notices: NoticesTab, templates: TemplatesTab, daily: DailyOpsTab };

export default function CommsView() {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const espacio = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0];
  const tab = TABS.find((x) => x === params.get("tab")) ?? "notices";
  const refs = useRef<Partial<Record<Tab, HTMLButtonElement | null>>>({});
  const poner = (clave: string, valor: string) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        n.set(clave, valor);
        return n;
      },
      { replace: true },
    );
  const mover = (e: KeyboardEvent) => {
    const paso = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
    if (!paso) return;
    e.preventDefault();
    const sig = TABS[(TABS.indexOf(tab) + paso + TABS.length) % TABS.length]!;
    poner("tab", sig);
    refs.current[sig]?.focus();
  };
  const Panel = PANEL[tab];

  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap) lg:min-h-full">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <h1 className="text-title font-semibold text-fg">{t("comms.title")}</h1>
          <p className="text-sm text-fg-2">{t("comms.hint")}</p>
        </div>
        {espacios.length > 1 ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("comms.space")}
            <NativeSelect className="w-56" value={espacio?.slug} onChange={(e) => poner(SPACE_PARAM, e.target.value)}>
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : espacio ? (
          <p className="text-sm font-medium text-fg-2">{espacio.name}</p>
        ) : null}
      </header>
      <div role="tablist" aria-label={t("comms.tabs")} className="flex gap-1 border-b border-border">
        {TABS.map((x) => (
          <button
            key={x}
            ref={(el) => {
              refs.current[x] = el;
            }}
            type="button"
            role="tab"
            id={`cm-tab-${x}`}
            aria-selected={tab === x}
            aria-controls="cm-panel"
            tabIndex={tab === x ? 0 : -1}
            onClick={() => poner("tab", x)}
            onKeyDown={mover}
            className={cn(
              "-mb-px border-b-2 px-3 py-2 text-sm font-medium transition-colors duration-(--dur-fast) motion-reduce:transition-none",
              tab === x ? "border-accent text-fg" : "border-transparent text-fg-2 hover:text-fg",
            )}
          >
            {t(LABEL[x])}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="cm-panel" aria-labelledby={`cm-tab-${tab}`} className="flex min-w-0 flex-1 flex-col">
        {espacio ? (
          <div
            key={`${tab}-${espacio.space_id}`}
            className="motion-fade flex flex-1 flex-col starting:translate-y-1 starting:opacity-0"
          >
            <Panel spaceId={espacio.space_id} />
          </div>
        ) : status === "pending" ? (
          <Skeleton className="h-40" />
        ) : (
          <EmptyState icon={Megaphone} title={t("comms.noSpaces")} hint={t("comms.noSpacesHint")} />
        )}
      </div>
    </section>
  );
}
