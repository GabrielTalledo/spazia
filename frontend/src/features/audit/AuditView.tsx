// Vista «Auditoría» (/admin/audit, FE-91, D-18, DLT-019): historial de acciones solo de lectura, filtrable por persona, acción, espacio y fecha.
// Sin equivalente en el MVP; base de estructura: la lista de personas de la administración (admin/PeoplePanel) con cursor y filtros.
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { ScrollText, Search, X } from "lucide-react";
import { useId, useMemo, useState, type FormEvent } from "react";
import { useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { registerMessages, t, type Key } from "../../i18n";
import { dayToIso, listAllUsers, listAuditLogs, type AuditEntry, type AuditFilters } from "./api";
import { auditMessages } from "./messages";
import { CAMPO, Campo, Estados, formatWhen } from "./parts";

registerMessages(auditMessages);

const ACCIONES = Object.keys(auditMessages)
  .filter((k) => k.startsWith("audit.act.") && k !== "audit.act.other")
  .map((k) => k.slice("audit.act.".length));
const COLUMNAS = "md:grid-cols-[9.5rem_minmax(0,1fr)_minmax(0,2fr)_minmax(0,1fr)_minmax(0,1.2fr)]";
const VACIO = { actor: "", action: "", space: "", from: "", to: "" };
type Borrador = typeof VACIO;

const accionTexto = (a: string) => {
  const clave = `audit.act.${a}`;
  return clave in auditMessages ? t(clave as Key) : t("audit.act.other");
};

/** Une las filas seguidas idénticas del mismo segundo (misma persona, acción, espacio y motivo) en una con su cuenta. */
export function agrupar(filas: AuditEntry[]): { e: AuditEntry; veces: number }[] {
  const grupos: { e: AuditEntry; veces: number }[] = [];
  for (const e of filas) {
    const previo = grupos[grupos.length - 1];
    const igual =
      previo &&
      previo.e.ts.slice(0, 19) === e.ts.slice(0, 19) &&
      previo.e.actor_id === e.actor_id &&
      previo.e.action === e.action &&
      previo.e.space_id === e.space_id &&
      (previo.e.reason ?? "") === (e.reason ?? "");
    if (igual) previo.veces += 1;
    else grupos.push({ e, veces: 1 });
  }
  return grupos;
}

function Fila({ e, quien, lugar, veces }: { e: AuditEntry; quien: string; lugar: string; veces: number }) {
  return (
    <li className={`grid items-baseline gap-x-3 gap-y-0.5 px-(--pad-card) py-2 md:items-center ${COLUMNAS}`}>
      <span className="num text-xs text-fg-2">{formatWhen(e.ts)}</span>
      <span className="min-w-0 truncate text-sm text-fg">{quien}</span>
      <span className="min-w-0 text-sm font-medium text-fg md:truncate">
        {accionTexto(e.action)}
        {veces > 1 ? <span className="num ml-1.5 text-xs text-fg-3">{t("audit.times", { n: veces })}</span> : null}
      </span>
      <span className="min-w-0 truncate text-xs text-fg-2">{lugar}</span>
      <span className="min-w-0 truncate text-xs text-fg-2">{e.reason ?? ""}</span>
    </li>
  );
}

export default function AuditView() {
  const id = useId();
  const [borrador, setBorrador] = useState<Borrador>(VACIO);
  const [aplicado, setAplicado] = useState<Borrador>(VACIO);
  const { espacios } = useSpaces();
  const personas = useQuery({ queryKey: ["audit", "people"], queryFn: listAllUsers, staleTime: 60_000 });
  const nombres = useMemo(
    () => new Map((personas.data ?? []).flatMap((u) => (u.user_id ? [[u.user_id, u.display_name] as const] : []))),
    [personas.data],
  );
  const lugares = useMemo(() => new Map(espacios.map((s) => [s.space_id, s.name])), [espacios]);
  const desordenado = Boolean(borrador.from && borrador.to && borrador.from > borrador.to);

  const filtros: AuditFilters = {
    actor_id: aplicado.actor || undefined,
    action: aplicado.action || undefined,
    space_id: aplicado.space || undefined,
    from: dayToIso(aplicado.from),
    to: dayToIso(aplicado.to, true),
  };
  const consulta = useInfiniteQuery({
    queryKey: ["audit", "list", filtros],
    queryFn: ({ pageParam }) => listAuditLogs(filtros, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (u) => u.next_cursor ?? undefined,
  });
  const filas = consulta.data?.pages.flatMap((p) => p.items) ?? [];
  const hayFiltros = Object.values(aplicado).some(Boolean);
  const poner = (k: keyof Borrador) => (v: string) => setBorrador((b) => ({ ...b, [k]: v }));
  const buscar = (ev: FormEvent) => {
    ev.preventDefault();
    if (!desordenado) setAplicado(borrador);
  };
  const limpiar = () => {
    setBorrador(VACIO);
    setAplicado(VACIO);
  };

  return (
    <div className="grid gap-(--gap) pb-(--gap)">
      <header className="grid gap-1">
        <h1 className="text-title font-semibold text-fg">{t("audit.title")}</h1>
        <p className="text-sm text-fg-2">{t("audit.hint")}</p>
      </header>
      <form
        onSubmit={buscar}
        aria-label={t("audit.filters")}
        className="grid items-start gap-2 rounded-card border border-border bg-surface p-(--pad-card) sm:grid-cols-2 lg:grid-cols-[repeat(5,minmax(0,1fr))_auto]"
      >
        <Campo id={`${id}-who`} label={t("audit.who")}>
          <select
            id={`${id}-who`}
            className={CAMPO}
            value={borrador.actor}
            onChange={(e) => poner("actor")(e.target.value)}
          >
            <option value="">{t("audit.anyone")}</option>
            {[...nombres].map(([uid, nombre]) => (
              <option key={uid} value={uid}>
                {nombre}
              </option>
            ))}
          </select>
        </Campo>
        <Campo id={`${id}-act`} label={t("audit.action")}>
          <select
            id={`${id}-act`}
            className={CAMPO}
            value={borrador.action}
            onChange={(e) => poner("action")(e.target.value)}
          >
            <option value="">{t("audit.anyAction")}</option>
            {ACCIONES.map((a) => (
              <option key={a} value={a}>
                {accionTexto(a)}
              </option>
            ))}
          </select>
        </Campo>
        <Campo id={`${id}-sp`} label={t("audit.space")}>
          <select
            id={`${id}-sp`}
            className={CAMPO}
            value={borrador.space}
            onChange={(e) => poner("space")(e.target.value)}
          >
            <option value="">{t("audit.anySpace")}</option>
            {espacios.map((s) => (
              <option key={s.space_id} value={s.space_id}>
                {s.name}
              </option>
            ))}
          </select>
        </Campo>
        <Campo id={`${id}-from`} label={t("audit.from")}>
          <input
            id={`${id}-from`}
            type="date"
            className={CAMPO}
            value={borrador.from}
            max={borrador.to || undefined}
            onChange={(e) => poner("from")(e.target.value)}
          />
        </Campo>
        <Campo id={`${id}-to`} label={t("audit.to")} error={desordenado ? t("audit.dateOrder") : undefined}>
          <input
            id={`${id}-to`}
            type="date"
            className={CAMPO}
            value={borrador.to}
            min={borrador.from || undefined}
            aria-invalid={desordenado || undefined}
            aria-describedby={desordenado ? `${id}-to-err` : undefined}
            onChange={(e) => poner("to")(e.target.value)}
          />
        </Campo>
        <div className="flex flex-wrap items-end gap-2 self-end sm:col-span-2 lg:col-span-1">
          <Button type="submit" disabled={desordenado}>
            <Search size={14} aria-hidden="true" />
            {t("audit.search")}
          </Button>
          <Button
            type="button"
            variant="outline"
            onClick={limpiar}
            disabled={!hayFiltros && !Object.values(borrador).some(Boolean)}
          >
            <X size={14} aria-hidden="true" />
            {t("audit.clear")}
          </Button>
        </div>
      </form>
      <p role="status" aria-live="polite" className="num text-xs text-fg-2">
        {consulta.status === "success" && filas.length ? t("audit.count", { n: filas.length }) : ""}
      </p>
      <Estados
        status={consulta.status}
        vacio={filas.length === 0}
        icon={ScrollText}
        errorTitle={t("audit.error")}
        emptyTitle={t(hayFiltros ? "audit.empty" : "audit.emptyAll")}
        emptyHint={t(hayFiltros ? "audit.emptyHint" : "audit.emptyAllHint")}
        onRetry={() => void consulta.refetch()}
      >
        <div className="overflow-hidden rounded-card border border-border bg-surface">
          <div
            className={`hidden gap-x-3 border-b border-border bg-hover px-(--pad-card) py-1.5 text-xs font-medium text-fg-3 md:grid ${COLUMNAS}`}
            aria-hidden="true"
          >
            <span>{t("audit.col.when")}</span>
            <span>{t("audit.col.who")}</span>
            <span>{t("audit.col.action")}</span>
            <span>{t("audit.col.space")}</span>
            <span>{t("audit.col.reason")}</span>
          </div>
          <ul aria-label={t("audit.list")} className="divide-y divide-border">
            {agrupar(filas).map(({ e, veces }) => (
              <Fila
                key={e.audit_log_id}
                e={e}
                veces={veces}
                quien={e.actor_id ? (nombres.get(e.actor_id) ?? t("audit.deletedPerson")) : t("audit.system")}
                lugar={(e.space_id && lugares.get(e.space_id)) || t("audit.noSpace")}
              />
            ))}
          </ul>
        </div>
      </Estados>
      {consulta.hasNextPage ? (
        <Button
          variant="outline"
          className="justify-self-center"
          disabled={consulta.isFetchingNextPage}
          onClick={() => void consulta.fetchNextPage()}
        >
          {t(consulta.isFetchingNextPage ? "state.loading" : "audit.loadMore")}
        </Button>
      ) : null}
    </div>
  );
}
