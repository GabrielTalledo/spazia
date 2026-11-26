// Vista «Usuarios y roles» (/admin/users, FE-83, SD-10, D-09): personas, dominios y correos permitidos en pestañas.
// Cada cambio sensible pide el segundo factor si venció su ventana; los resultados se anuncian en una región viva.
import { AtSign, Globe, UsersRound } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { useTotpGuard } from "../identity/TotpDialog";
import { DomainsPanel, EmailsPanel } from "./AccessLists";
import { PeoplePanel } from "./PeoplePanel";
import "./registerMessages";

const PESTANAS = [
  { id: "people", icon: UsersRound },
  { id: "domains", icon: Globe },
  { id: "emails", icon: AtSign },
] as const;
type Pestana = (typeof PESTANAS)[number]["id"];

function useAviso() {
  const [aviso, setAviso] = useState<{ texto: string; n: number } | null>(null);
  useEffect(() => {
    if (!aviso) return;
    const id = setTimeout(() => setAviso(null), 5000);
    return () => clearTimeout(id);
  }, [aviso]);
  return {
    aviso: aviso?.texto ?? null,
    clave: aviso?.n ?? 0,
    avisar: (texto: string) => setAviso((p) => ({ texto, n: (p?.n ?? 0) + 1 })),
  };
}

export default function UsersView() {
  const [activa, setActiva] = useState<Pestana>("people");
  const { run, dialog } = useTotpGuard();
  const { aviso, clave, avisar } = useAviso();
  const base = useId();
  const lista = useRef<HTMLDivElement>(null);
  const mover = (e: KeyboardEvent, i: number) => {
    const paso = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (paso === undefined) return;
    e.preventDefault();
    const siguiente = PESTANAS[(i + paso + PESTANAS.length) % PESTANAS.length].id;
    setActiva(siguiente);
    lista.current?.querySelector<HTMLButtonElement>(`#${CSS.escape(`${base}-${siguiente}`)}`)?.focus();
  };
  return (
    <div className="grid gap-(--gap) pb-(--gap)">
      <header className="grid gap-1">
        <h1 className="text-title font-semibold text-fg">{t("route.users")}</h1>
        <p className="text-sm text-fg-2">{t("admin.hint")}</p>
      </header>
      <div
        ref={lista}
        role="tablist"
        aria-label={t("route.users")}
        className="flex gap-1 overflow-x-auto border-b border-border"
      >
        {PESTANAS.map(({ id, icon: Icono }, i) => {
          const sel = id === activa;
          return (
            <button
              key={id}
              id={`${base}-${id}`}
              type="button"
              role="tab"
              aria-selected={sel}
              aria-controls={`${base}-${id}-panel`}
              tabIndex={sel ? 0 : -1}
              onClick={() => setActiva(id)}
              onKeyDown={(e) => mover(e, i)}
              className={cn(
                "relative -mb-px inline-flex h-(--control-h) shrink-0 items-center gap-1.5 border-b-2 px-2 text-sm font-medium whitespace-nowrap",
                sel ? "border-accent text-fg" : "border-transparent text-fg-2 hover:text-fg",
              )}
            >
              <Icono size={14} aria-hidden="true" />
              {t(`admin.tab.${id}` as Key)}
            </button>
          );
        })}
      </div>
      <p role="status" aria-live="polite" className="min-h-0 text-sm">
        {aviso ? (
          <span
            key={clave}
            className="motion-fade inline-block rounded-control bg-accent-soft px-2 py-1 text-fg starting:-translate-y-1 starting:opacity-0"
          >
            {aviso}
          </span>
        ) : null}
      </p>
      <div
        role="tabpanel"
        id={`${base}-${activa}-panel`}
        aria-labelledby={`${base}-${activa}`}
        tabIndex={-1}
        className="outline-none"
      >
        {activa === "people" ? <PeoplePanel run={run} onNotice={avisar} /> : null}
        {activa === "domains" ? <DomainsPanel run={run} onNotice={avisar} /> : null}
        {activa === "emails" ? <EmailsPanel run={run} onNotice={avisar} /> : null}
      </div>
      {dialog}
    </div>
  );
}
