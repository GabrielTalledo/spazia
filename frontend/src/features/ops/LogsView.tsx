// Vista «Registros» (/ops/logs, FE-112, AP-17, CP-27): registros de la plataforma con búsqueda por código de seguimiento o de mensaje.
// El operador solo ve sus espacios (lo decide el servidor). Sin equivalente en el MVP; base: la lista con filtros de la auditoría.
import { useInfiniteQuery } from "@tanstack/react-query";
import { Route, Search, X } from "lucide-react";
import { useId, useState, type FormEvent } from "react";
import { useSpaces } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { registerMessages, t, type Key } from "../../i18n";
import {
  dayToIso,
  isMessageCode,
  isTraceCode,
  listAppLogs,
  type AppLogEntry,
  type LogFilters,
  type LogLevel,
} from "../audit/api";
import { CAMPO, Campo, Estados, formatWhen } from "../audit/parts";
import { opsMessages } from "./messages";

registerMessages(opsMessages);

const NIVELES: LogLevel[] = ["error", "warn", "info", "debug"];
const TONO = { error: "critical", warn: "warn", info: "accent", debug: "nodata" } as const;
const COLUMNAS = "md:grid-cols-[9.5rem_6.5rem_7rem_minmax(0,1fr)_9rem]";
const VACIO = { space: "", level: "", trace: "", msg: "", from: "", to: "" };
type Borrador = typeof VACIO;

const area = (m: string) => {
  const clave = `logs.area.${m}`;
  return clave in opsMessages ? t(clave as Key) : t("logs.area.other");
};

function Fila({ e, onFollow }: { e: AppLogEntry; onFollow: (codigo: string) => void }) {
  const codigo = e.correlation_id ?? e.msg_id;
  return (
    <li className={`grid items-baseline gap-x-3 gap-y-0.5 px-(--pad-card) py-2 md:items-center ${COLUMNAS}`}>
      <span className="num text-xs text-fg-2">{formatWhen(e.ts)}</span>
      <span>
        <Badge tone={TONO[e.level]} dot>
          {t(`logs.level.${e.level}`)}
        </Badge>
      </span>
      <span className="min-w-0 truncate text-xs text-fg-2">{area(e.module)}</span>
      <span className="min-w-0 text-sm break-words text-fg md:truncate md:break-normal" title={e.message}>
        {e.message}
      </span>
      {codigo ? (
        <Button
          variant="ghost"
          className="h-6 justify-self-start px-1.5 text-xs"
          onClick={() => onFollow(codigo)}
          aria-label={t("logs.follow")}
        >
          <Route size={12} aria-hidden="true" />
          <span className="num">{codigo.slice(0, 8)}</span>
        </Button>
      ) : (
        <span className="text-xs text-fg-3">{t("logs.noTrace")}</span>
      )}
    </li>
  );
}

export default function LogsView() {
  const id = useId();
  const me = useMe();
  const { espacios } = useSpaces();
  const [borrador, setBorrador] = useState<Borrador>(VACIO);
  const [aplicado, setAplicado] = useState<Borrador>(VACIO);
  const [intentado, setIntentado] = useState(false);
  const traza = borrador.trace.trim();
  const mensaje = borrador.msg.trim();
  const errTraza = intentado && traza && !isTraceCode(traza) ? t("logs.traceInvalid") : undefined;
  const errMsg = intentado && mensaje && !isMessageCode(mensaje) ? t("logs.messageInvalid") : undefined;
  const desordenado = Boolean(borrador.from && borrador.to && borrador.from > borrador.to);

  const filtros: LogFilters = {
    space_id: aplicado.space || undefined,
    level: (aplicado.level || undefined) as LogLevel | undefined,
    correlation_id: aplicado.trace.trim() || undefined,
    msg_id: aplicado.msg.trim() || undefined,
    from: dayToIso(aplicado.from),
    to: dayToIso(aplicado.to, true),
  };
  const consulta = useInfiniteQuery({
    queryKey: ["ops", "logs", filtros],
    queryFn: ({ pageParam }) => listAppLogs(filtros, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (u) => u.next_cursor ?? undefined,
  });
  const filas = consulta.data?.pages.flatMap((p) => p.items) ?? [];
  const hayFiltros = Object.values(aplicado).some(Boolean);
  const poner = (k: keyof Borrador) => (v: string) => setBorrador((b) => ({ ...b, [k]: v }));
  const buscar = (ev: FormEvent) => {
    ev.preventDefault();
    setIntentado(true);
    if (desordenado || (traza && !isTraceCode(traza)) || (mensaje && !isMessageCode(mensaje))) return;
    setAplicado(borrador);
  };
  const seguir = (codigo: string) => {
    const siguiente = { ...VACIO, ...(isTraceCode(codigo) ? { trace: codigo } : { msg: codigo }) };
    setBorrador(siguiente);
    setAplicado(siguiente);
    setIntentado(false);
  };
  const limpiar = () => {
    setBorrador(VACIO);
    setAplicado(VACIO);
    setIntentado(false);
  };

  return (
    <div className="grid gap-(--gap) pb-(--gap)">
      <header className="grid gap-1">
        <h1 className="text-title font-semibold text-fg">{t("logs.title")}</h1>
        <p className="text-sm text-fg-2">{t("logs.hint")}</p>
      </header>
      <form
        onSubmit={buscar}
        noValidate
        aria-label={t("logs.filters")}
        className="grid items-start gap-2 rounded-card border border-border bg-surface p-(--pad-card) sm:grid-cols-2 lg:grid-cols-4"
      >
        <Campo id={`${id}-tr`} label={t("logs.trace")} hint={t("logs.traceHint")} error={errTraza}>
          <input
            id={`${id}-tr`}
            type="text"
            className={`${CAMPO} num`}
            value={borrador.trace}
            autoComplete="off"
            spellCheck={false}
            aria-invalid={errTraza ? true : undefined}
            aria-describedby={errTraza ? `${id}-tr-err` : `${id}-tr-hint`}
            onChange={(e) => poner("trace")(e.target.value)}
          />
        </Campo>
        <Campo id={`${id}-ms`} label={t("logs.message")} error={errMsg}>
          <input
            id={`${id}-ms`}
            type="text"
            className={`${CAMPO} num`}
            value={borrador.msg}
            autoComplete="off"
            spellCheck={false}
            aria-invalid={errMsg ? true : undefined}
            aria-describedby={errMsg ? `${id}-ms-err` : undefined}
            onChange={(e) => poner("msg")(e.target.value)}
          />
        </Campo>
        <Campo id={`${id}-sp`} label={t("logs.space")}>
          <select
            id={`${id}-sp`}
            className={CAMPO}
            value={borrador.space}
            onChange={(e) => poner("space")(e.target.value)}
          >
            <option value="">{t(me.role === "admin" ? "logs.anySpaceAdmin" : "logs.anySpace")}</option>
            {espacios.map((s) => (
              <option key={s.space_id} value={s.space_id}>
                {s.name}
              </option>
            ))}
          </select>
        </Campo>
        <Campo id={`${id}-lv`} label={t("logs.level")}>
          <select
            id={`${id}-lv`}
            className={CAMPO}
            value={borrador.level}
            onChange={(e) => poner("level")(e.target.value)}
          >
            <option value="">{t("logs.anyLevel")}</option>
            {NIVELES.map((n) => (
              <option key={n} value={n}>
                {t(`logs.level.${n}`)}
              </option>
            ))}
          </select>
        </Campo>
        <Campo id={`${id}-from`} label={t("logs.from")}>
          <input
            id={`${id}-from`}
            type="date"
            className={CAMPO}
            value={borrador.from}
            max={borrador.to || undefined}
            onChange={(e) => poner("from")(e.target.value)}
          />
        </Campo>
        <Campo id={`${id}-to`} label={t("logs.to")} error={desordenado ? t("logs.dateOrder") : undefined}>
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
        <div className="flex flex-wrap items-end gap-2 self-end sm:col-span-2">
          <Button type="submit" disabled={desordenado}>
            <Search size={14} aria-hidden="true" />
            {t("logs.search")}
          </Button>
          <Button
            type="button"
            variant="outline"
            onClick={limpiar}
            disabled={!hayFiltros && !Object.values(borrador).some(Boolean)}
          >
            <X size={14} aria-hidden="true" />
            {t("logs.clear")}
          </Button>
        </div>
      </form>
      <p role="status" aria-live="polite" className="num text-xs text-fg-2">
        {consulta.status === "success" && filas.length ? t("logs.count", { n: filas.length }) : ""}
      </p>
      <Estados
        status={consulta.status}
        vacio={filas.length === 0}
        icon={Route}
        errorTitle={t("logs.error")}
        emptyTitle={t("logs.empty")}
        emptyHint={t("logs.emptyHint")}
        onRetry={() => void consulta.refetch()}
      >
        <div className="overflow-hidden rounded-card border border-border bg-surface">
          <div
            className={`hidden gap-x-3 border-b border-border bg-hover px-(--pad-card) py-1.5 text-xs font-medium text-fg-3 md:grid ${COLUMNAS}`}
            aria-hidden="true"
          >
            <span>{t("logs.col.when")}</span>
            <span>{t("logs.col.level")}</span>
            <span>{t("logs.col.area")}</span>
            <span>{t("logs.col.message")}</span>
            <span>{t("logs.col.trace")}</span>
          </div>
          <ul aria-label={t("logs.list")} className="divide-y divide-border">
            {filas.map((e) => (
              <Fila key={e.app_log_id} e={e} onFollow={seguir} />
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
          {t(consulta.isFetchingNextPage ? "state.loading" : "logs.loadMore")}
        </Button>
      ) : null}
    </div>
  );
}
