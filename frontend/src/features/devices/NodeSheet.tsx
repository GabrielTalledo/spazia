// Ficha del nodo (SPEC-009 R3, R4, R14): cabecera y pestañas «Configuración», «Telemetría» y «Eventos»; ficha ajena o inexistente = un solo vacío.
import { SearchX, X } from "lucide-react";
import { useRef, type KeyboardEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { cn } from "../../lib/cn";
import { t, type Key } from "../../i18n";
import { ConfigTab } from "./ConfigTab";
import { MaintenanceSession } from "./MaintenanceSession";
import { EventsTab } from "./EventsTab";
import { useDeviceNode } from "./hooks";
import { NodeModeCard } from "./NodeMode";
import { NodeStatusCard } from "./NodeStatusCard";
import { ScreenTab } from "./ScreenTab";
import { QuarantinePanel } from "./QuarantinePanel";
import { TelemetryTab, RANGES, type Range } from "./TelemetryTab";

const TABS = ["config", "telemetry", "events", "screen", "maintenance"] as const;
type Tab = (typeof TABS)[number];
const TAB_LABEL: Record<Tab, Key> = {
  config: "devices.tab.config",
  telemetry: "devices.tab.telemetry",
  events: "devices.tab.events",
  screen: "devices.tab.screen",
  maintenance: "maint.title",
};

export function MissingNode() {
  return (
    <div data-testid="node-sheet-missing">
      <EmptyState icon={SearchX} title={t("devices.missing.title")} hint={t("devices.missing.hint")} />
    </div>
  );
}

interface Props {
  nodeId: string;
  name: string;
  admin: boolean;
  /** En pantallas angostas la ficha ocupa todo y ofrece volver; en anchas, cerrarla. */
  wide: boolean;
}

export function NodeSheet({ nodeId, name, admin, wide }: Props) {
  const nodo = useDeviceNode(nodeId);
  const [params, setParams] = useSearchParams();
  // La sesión de mantenimiento es solo de administración (FE-62): la pestaña no existe para otros roles.
  const tabs = admin ? TABS : TABS.filter((x) => x !== "maintenance");
  const tab: Tab = (tabs as readonly string[]).includes(params.get("tab") ?? "")
    ? (params.get("tab") as Tab)
    : "config";
  const rango: Range = (params.get("range") as Range) in RANGES ? (params.get("range") as Range) : "24h";
  const refs = useRef<Record<string, HTMLButtonElement | null>>({});
  const poner = (cambios: Record<string, string>) =>
    setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), ...cambios }), { replace: true });

  if (nodo.ausente) return <MissingNode />;
  if (nodo.isError)
    return (
      <EmptyState
        icon={SearchX}
        title={t("devices.error.title")}
        hint={t("devices.error.hint")}
        action={<Button onClick={() => void nodo.refetch()}>{t("state.retry")}</Button>}
      />
    );
  if (!nodo.data) return <Skeleton className="h-full min-h-96" />;
  const node = nodo.data;

  const teclado = (e: KeyboardEvent, i: number) => {
    const paso = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
    if (!paso) return;
    e.preventDefault();
    const destino = tabs[(i + paso + tabs.length) % tabs.length];
    poner({ tab: destino });
    refs.current[destino]?.focus();
  };

  return (
    <article
      aria-label={t("devices.sheet.label")}
      className="flex min-w-0 flex-col gap-3 rounded-card lg:h-full lg:min-h-0 border border-border bg-surface p-(--pad-card)"
    >
      <div className="flex items-start gap-2">
        <div className="min-w-0 flex-1">
          <NodeStatusCard node={node} name={name} admin={admin} />
        </div>
        <Button variant="ghost" size="icon" asChild>
          <Link to={{ pathname: "/ops/devices", search: "" }} aria-label={t(wide ? "devices.close" : "devices.back")}>
            <X size={14} aria-hidden="true" />
          </Link>
        </Button>
      </div>
      <div
        role="tablist"
        aria-label={t("devices.tabs.label")}
        className="-mx-(--pad-card) flex gap-1 overflow-x-auto border-b border-border px-(--pad-card)"
      >
        {tabs.map((id, i) => (
          <button
            key={id}
            ref={(el) => {
              refs.current[id] = el;
            }}
            role="tab"
            id={`tab-${id}`}
            aria-selected={tab === id}
            aria-controls="tabpanel-devices"
            tabIndex={tab === id ? 0 : -1}
            onClick={() => poner({ tab: id })}
            onKeyDown={(e) => teclado(e, i)}
            className={cn(
              "h-(--control-h) shrink-0 border-b-2 px-3 text-base whitespace-nowrap transition-colors duration-(--dur-fast)",
              tab === id ? "border-accent font-medium text-fg" : "border-transparent text-fg-2 hover:text-fg",
            )}
          >
            {t(TAB_LABEL[id])}
          </button>
        ))}
      </div>
      <div
        role="tabpanel"
        id="tabpanel-devices"
        aria-labelledby={`tab-${tab}`}
        className="@container flex flex-col gap-3 lg:min-h-0 lg:flex-1 lg:overflow-y-auto"
      >
        {tab === "config" ? (
          <>
            <ConfigTab node={node} admin={admin} />
            <NodeModeCard node={node} name={name} />
            {admin ? <QuarantinePanel node={node} /> : null}
          </>
        ) : null}
        {tab === "telemetry" ? (
          <TelemetryTab nodeId={nodeId} range={rango} onRange={(r) => poner({ range: r })} />
        ) : null}
        {tab === "screen" ? <ScreenTab node={node} /> : null}
        {tab === "events" ? <EventsTab node={node} admin={admin} /> : null}
        {tab === "maintenance" && admin ? <MaintenanceSession node={node} /> : null}
      </div>
    </article>
  );
}
