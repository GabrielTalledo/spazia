// Vista «API y webhooks» (/admin/api, FE-87, FE-88; solo administrador): claves de la API pública con su alcance, cuota y uso,
// y webhooks firmados por espacio con sus entregas. Pestaña, espacio y selección viven en la URL. Base: ModelsView.
import { KeyRound, Plus, TriangleAlert, Webhook as WebhookIcon } from "lucide-react";
import { useId, useRef, useState, type KeyboardEvent } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { integrationMessages } from "../../i18n/es/integration";
import { cn } from "../../lib/cn";
import { useSpaces } from "../../app/useSpaces";
import { useTotpGuard } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import type { Webhook } from "./api";
import { ClientDetail } from "./ClientDetail";
import { ClientDialog } from "./ClientDialog";
import { ClientsTable } from "./ClientsTable";
import { HookDetail } from "./HookDetail";
import { HookDialog } from "./HookDialog";
import { HooksTable } from "./HooksTable";
import { useClients, useWebhooks } from "./hooks";
import { sortClients } from "./model";
import { RevealDialog } from "./parts";
import { SensorThingsPanel } from "./SensorThingsPanel";

registerMessages(integrationMessages);

type Tab = "keys" | "hooks";
const TABS: { tab: Tab; label: Key; icon: typeof KeyRound }[] = [
  { tab: "keys", label: "apiadm.tab.keys", icon: KeyRound },
  { tab: "hooks", label: "apiadm.tab.hooks", icon: WebhookIcon },
];

function Summary({ cells }: { cells: [Key, number][] }) {
  return (
    <ul aria-label={t("apiadm.sum.label")} className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
      {cells.map(([clave, valor]) => (
        <li
          key={clave}
          className="flex items-baseline justify-between gap-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5"
        >
          <span className="text-sm text-fg-2">{t(clave)}</span>
          <span key={valor} className="datum-flash num text-base font-semibold text-fg">
            {valor}
          </span>
        </li>
      ))}
    </ul>
  );
}

function Tabs({ value, onChange, panel }: { value: Tab; onChange: (t: Tab) => void; panel: string }) {
  const refs = useRef<Record<Tab, HTMLButtonElement | null>>({ keys: null, hooks: null });
  const teclas = (e: KeyboardEvent) => {
    if (e.key !== "ArrowRight" && e.key !== "ArrowLeft" && e.key !== "Home" && e.key !== "End") return;
    e.preventDefault();
    const i = TABS.findIndex((x) => x.tab === value);
    const n =
      e.key === "Home"
        ? 0
        : e.key === "End"
          ? TABS.length - 1
          : (i + (e.key === "ArrowRight" ? 1 : -1) + TABS.length) % TABS.length;
    onChange(TABS[n].tab);
    refs.current[TABS[n].tab]?.focus();
  };
  return (
    <div
      role="tablist"
      aria-label={t("apiadm.tabs")}
      onKeyDown={teclas}
      className="inline-flex w-fit gap-0.5 rounded-control border border-border bg-sunken p-0.5"
    >
      {TABS.map(({ tab, label, icon: Icono }) => {
        const activa = tab === value;
        return (
          <button
            key={tab}
            ref={(el) => {
              refs.current[tab] = el;
            }}
            type="button"
            role="tab"
            id={`${panel}-${tab}`}
            aria-selected={activa}
            aria-controls={panel}
            tabIndex={activa ? 0 : -1}
            onClick={() => onChange(tab)}
            className={cn(
              "inline-flex h-7 items-center gap-1.5 rounded-[calc(var(--radius-control)-2px)] px-2.5 text-sm transition-[background-color,color] duration-(--dur-fast) motion-reduce:transition-none",
              activa ? "bg-surface font-medium text-fg shadow-card" : "text-fg-2 hover:text-fg",
            )}
          >
            <Icono size={14} aria-hidden="true" />
            {t(label)}
          </button>
        );
      })}
    </div>
  );
}

function Loading() {
  return (
    <section className="flex flex-col gap-(--gap) pb-(--gap)" role="status" aria-label={t("state.loading")}>
      <Skeleton className="h-12" />
      <Skeleton className="h-9" />
      <div className="grid gap-(--gap) xl:grid-cols-2">
        <Skeleton className="h-64" />
        <Skeleton className="h-80" />
      </div>
    </section>
  );
}

export default function ApiAdminView() {
  const [params, setParams] = useSearchParams();
  const clientes = useClients();
  const { espacios } = useSpaces();
  const { run, dialog } = useTotpGuard();
  const panelId = useId();
  const detalle = useRef<HTMLDivElement>(null);
  const [creandoClave, setCreandoClave] = useState(false);
  const [formHook, setFormHook] = useState<Webhook | "new" | null>(null);
  const [revelar, setRevelar] = useState<{ value: string; kind: "key" | "secret" } | null>(null);
  const [aviso, setAviso] = useState<Key | null>(null);

  const tab: Tab = params.get("tab") === "hooks" ? "hooks" : "keys";
  const espacio = espacios.find((e) => e.slug === params.get("space")) ?? espacios[0];
  const espacioId = espacio?.space_id;
  const hooks = useWebhooks(espacioId);
  const lista = sortClients(clientes.data ?? []);
  const webhooks = hooks.data ?? [];
  const clave = lista.find((c) => c.api_client_id === params.get("client")) ?? lista[0];
  const hook = webhooks.find((w) => w.webhook_id === params.get("hook")) ?? webhooks[0];

  const fijar = (cambios: Record<string, string | null>) => {
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        for (const [k, v] of Object.entries(cambios)) {
          if (v) n.set(k, v);
          else n.delete(k);
        }
        return n;
      },
      { replace: true },
    );
  };
  const elegir = (k: "client" | "hook", id: string) => {
    fijar({ [k]: id });
    // En una sola columna la ficha queda debajo de la lista: se lleva a la vista.
    if (!window.matchMedia("(min-width: 80rem)").matches)
      requestAnimationFrame(() => detalle.current?.scrollIntoView({ block: "start" }));
  };

  if (clientes.status === "pending") return <Loading />;

  const resumen: [Key, number][] = [
    ["apiadm.sum.keys", lista.filter((c) => c.status !== "revoked").length],
    ["apiadm.sum.revoked", lista.filter((c) => c.status === "revoked").length],
    ["apiadm.sum.hooks", webhooks.filter((w) => w.status === "active").length],
    ["apiadm.sum.stopped", webhooks.filter((w) => w.status === "disabled").length],
  ];

  const claves = () => {
    if (clientes.status === "error")
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t("apiadm.keys.error")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void clientes.refetch()}>{t("state.retry")}</Button>}
        />
      );
    if (lista.length === 0)
      return <EmptyState icon={KeyRound} title={t("apiadm.keys.empty")} hint={t("apiadm.keys.emptyHint")} />;
    return (
      <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <Module title={t("apiadm.keys.title")} hint={t("apiadm.keys.hint")} icon={KeyRound}>
          <ClientsTable
            clients={lista}
            selected={clave?.api_client_id ?? null}
            onSelect={(id) => elegir("client", id)}
          />
        </Module>
        <div ref={detalle} className="min-w-0 scroll-mt-14">
          {clave ? (
            <ClientDetail key={clave.api_client_id} client={clave} spaces={espacios} run={run} />
          ) : (
            <EmptyState icon={KeyRound} title={t("apiadm.usage.pick")} hint={t("apiadm.usage.pickHint")} />
          )}
        </div>
      </div>
    );
  };

  const selector = (
    <label className="flex items-center gap-2 text-sm text-fg-2">
      {t("apiadm.hooks.space")}
      <select
        value={espacio?.slug ?? ""}
        onChange={(e) => fijar({ space: e.target.value, hook: null })}
        className="h-(--control-h) max-w-48 min-w-0 rounded-control border border-border-strong bg-surface px-2 text-sm text-fg hover:border-fg-3"
      >
        {espacios.map((s) => (
          <option key={s.space_id} value={s.slug}>
            {s.name}
          </option>
        ))}
      </select>
    </label>
  );

  const avisos = () => {
    if (!espacioId)
      return <EmptyState icon={WebhookIcon} title={t("apiadm.hooks.noSpaces")} hint={t("apiadm.hooks.noSpacesHint")} />;
    const cuerpo = () => {
      if (hooks.status === "pending") return <Skeleton className="h-40" />;
      if (hooks.status === "error")
        return (
          <EmptyState
            icon={TriangleAlert}
            title={t("apiadm.hooks.error")}
            hint={t("state.errorHint")}
            action={<Button onClick={() => void hooks.refetch()}>{t("state.retry")}</Button>}
          />
        );
      if (webhooks.length === 0)
        return <EmptyState icon={WebhookIcon} title={t("apiadm.hooks.empty")} hint={t("apiadm.hooks.emptyHint")} />;
      return <HooksTable hooks={webhooks} selected={hook?.webhook_id ?? null} onSelect={(id) => elegir("hook", id)} />;
    };
    return (
      <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
        <Module
          title={t("apiadm.hooks.title")}
          hint={t("apiadm.hooks.hint")}
          icon={WebhookIcon}
          action={
            <Button variant="outline" onClick={() => setFormHook("new")}>
              <Plus size={14} aria-hidden="true" />
              {t("apiadm.hooks.new")}
            </Button>
          }
        >
          {selector}
          {cuerpo()}
        </Module>
        <div ref={detalle} className="min-w-0 scroll-mt-14">
          {hook ? (
            <HookDetail
              key={hook.webhook_id}
              hook={hook}
              space={espacioId}
              run={run}
              onEdit={() => setFormHook(hook)}
              onSecret={(s) => setRevelar({ value: s, kind: "secret" })}
              onDeleted={() => {
                fijar({ hook: null });
                setAviso("apiadm.hook.deleted");
              }}
            />
          ) : hooks.status === "success" && webhooks.length > 0 ? null : (
            <EmptyState icon={WebhookIcon} title={t("apiadm.hook.pick")} hint={t("apiadm.hook.pickHint")} />
          )}
        </div>
      </div>
    );
  };

  return (
    <section className="flex flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("apiadm.title")}</h1>
          <p className="text-sm text-fg-2">{t("apiadm.hint")}</p>
        </div>
        <Button onClick={() => setCreandoClave(true)}>
          <Plus size={14} aria-hidden="true" />
          {t("apiadm.keys.new")}
        </Button>
      </header>
      <Toast text={aviso ? t(aviso) : null} collapse />
      <Summary cells={resumen} />
      <Tabs value={tab} onChange={(v) => fijar({ tab: v === "keys" ? null : v })} panel={panelId} />
      <div id={panelId} role="tabpanel" aria-labelledby={`${panelId}-${tab}`} className="min-w-0">
        {tab === "keys" ? claves() : avisos()}
      </div>
      {/* La fachada SensorThings usa las mismas claves, permisos y cuota (FE-89): va bajo ellas, en la misma consola. */}
      {tab === "keys" ? <SensorThingsPanel run={run} /> : null}
      <ClientDialog
        open={creandoClave}
        spaces={espacios}
        run={run}
        onClose={() => setCreandoClave(false)}
        onCreated={(apiKey, id) => {
          setCreandoClave(false);
          fijar({ tab: null, client: id });
          setRevelar({ value: apiKey, kind: "key" });
        }}
      />
      {espacioId ? (
        <HookDialog
          target={formHook}
          space={espacioId}
          run={run}
          onClose={() => setFormHook(null)}
          onSaved={(id, secreto) => {
            setFormHook(null);
            fijar({ tab: "hooks", hook: id });
            if (secreto) setRevelar({ value: secreto, kind: "secret" });
            else setAviso("apiadm.hook.saved");
          }}
        />
      ) : null}
      <RevealDialog value={revelar?.value ?? null} kind={revelar?.kind ?? "key"} onDone={() => setRevelar(null)} />
      {dialog}
    </section>
  );
}
