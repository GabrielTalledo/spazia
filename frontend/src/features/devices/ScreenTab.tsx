// Pestaña «Pantalla» (FE-117, SD-04): mensajes manuales o programados para la pantalla del nodo, con vigencia y cancelación.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { MonitorSmartphone, X } from "lucide-react";
import { useState } from "react";
import { Badge, type BadgeTone } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import {
  WriteError,
  cancelDisplayMessage,
  createDisplayMessage,
  listDisplayMessages,
  type DeviceNode,
  type DisplayMessage,
} from "./api";
import { formatTime } from "./model";

const MAX_TEXT = 80;
const SEVERITIES = ["info", "warning", "critical"] as const;
/** Tipo del mensaje: el nodo elige estilo y animación de la pantalla según él (CAMBIO-017). */
export const STYLES = ["announcement", "info", "caution", "warning", "alert"] as const;
export type ScreenStyle = (typeof STYLES)[number];
const STATUS_TONE: Record<DisplayMessage["status"], BadgeTone> = {
  scheduled: "accent",
  active: "ok",
  finished: "nodata",
  cancelled: "nodata",
};
const CAMPO = "h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg";

/** Valor de `datetime-local` en hora local, a partir de un instante. */
const localValue = (d: Date) => new Date(d.getTime() - d.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);

function MessageForm({ node, spaceId }: { node: DeviceNode; spaceId: string }) {
  const cliente = useQueryClient();
  const [texto, setTexto] = useState("");
  const [severidad, setSeveridad] = useState<(typeof SEVERITIES)[number]>("info");
  const [estilo, setEstilo] = useState<ScreenStyle>("announcement");
  const [todos, setTodos] = useState(false);
  const [programar, setProgramar] = useState(false);
  const [inicio, setInicio] = useState(() => localValue(new Date(Date.now() + 15 * 60_000)));
  const [fin, setFin] = useState(() => localValue(new Date(Date.now() + 60 * 60_000)));
  const [aviso, setAviso] = useState<{ ok: boolean; texto: string } | null>(null);
  const finDate = new Date(fin);
  const inicioDate = programar ? new Date(inicio) : new Date();
  const errorFin =
    !fin || Number.isNaN(finDate.getTime()) || finDate <= inicioDate ? t("devices.screen.errEnd") : undefined;
  const errorTexto = texto.trim() === "" ? t("devices.screen.errText") : undefined;

  const publicar = useMutation({
    mutationFn: () =>
      createDisplayMessage(spaceId, {
        text: texto.trim(),
        severity: severidad,
        style: estilo,
        node_id: todos ? undefined : node.node_id,
        starts_at: programar ? inicioDate.toISOString() : undefined,
        ends_at: finDate.toISOString(),
      }),
    onSuccess: () => {
      setTexto("");
      setAviso({ ok: true, texto: t(programar ? "devices.screen.scheduled" : "devices.screen.published") });
      void cliente.invalidateQueries({ queryKey: ["devices", "screen", spaceId] });
    },
    onError: (e) =>
      setAviso({
        ok: false,
        texto: t(e instanceof WriteError && e.status === 422 ? "devices.screen.invalid" : "devices.screen.error"),
      }),
  });

  return (
    <form
      noValidate
      className="flex flex-col gap-2 rounded-card border border-border p-(--pad-card)"
      onSubmit={(e) => {
        e.preventDefault();
        setAviso(null);
        if (!errorTexto && !errorFin) publicar.mutate();
        else setAviso({ ok: false, texto: errorTexto ?? errorFin ?? "" });
      }}
    >
      <Field id="screen-text" label={t("devices.screen.text")} hint={t("devices.screen.textHint", { n: MAX_TEXT })}>
        <input
          id="screen-text"
          value={texto}
          maxLength={MAX_TEXT}
          onChange={(e) => setTexto(e.target.value)}
          aria-describedby="screen-text-hint"
          className={CAMPO}
        />
      </Field>
      <div className="grid grid-cols-1 gap-2 @lg:grid-cols-3">
        <Field id="screen-style" label={t("devices.screen.style")}>
          <select
            id="screen-style"
            value={estilo}
            onChange={(e) => setEstilo(e.target.value as ScreenStyle)}
            className={CAMPO}
          >
            {STYLES.map((s) => (
              <option key={s} value={s}>
                {t(`devices.screen.styleOpt.${s}` as Key)}
              </option>
            ))}
          </select>
        </Field>
        <Field id="screen-severity" label={t("devices.screen.severity")}>
          <select
            id="screen-severity"
            value={severidad}
            onChange={(e) => setSeveridad(e.target.value as typeof severidad)}
            className={CAMPO}
          >
            {SEVERITIES.map((s) => (
              <option key={s} value={s}>
                {t(`devices.screen.sev.${s}` as Key)}
              </option>
            ))}
          </select>
        </Field>
        <Field id="screen-end" label={t("devices.screen.end")} error={errorFin && fin ? errorFin : undefined}>
          <input
            id="screen-end"
            type="datetime-local"
            value={fin}
            onChange={(e) => setFin(e.target.value)}
            aria-invalid={errorFin ? true : undefined}
            className={CAMPO}
          />
        </Field>
      </div>
      <div className="flex flex-wrap gap-x-6 gap-y-1 text-sm text-fg">
        <label className="flex min-h-6 items-center gap-2">
          <input type="checkbox" checked={todos} onChange={(e) => setTodos(e.target.checked)} />
          {t("devices.screen.allNodes")}
        </label>
        <label className="flex min-h-6 items-center gap-2">
          <input type="checkbox" checked={programar} onChange={(e) => setProgramar(e.target.checked)} />
          {t("devices.screen.schedule")}
        </label>
      </div>
      {programar ? (
        <Field id="screen-start" label={t("devices.screen.start")}>
          <input
            id="screen-start"
            type="datetime-local"
            value={inicio}
            onChange={(e) => setInicio(e.target.value)}
            className={CAMPO}
          />
        </Field>
      ) : null}
      <div className="flex flex-wrap items-center gap-2">
        <Button type="submit" disabled={publicar.isPending}>
          {t(programar ? "devices.screen.submitSchedule" : "devices.screen.submitNow")}
        </Button>
        {aviso ? (
          <p
            role={aviso.ok ? "status" : "alert"}
            className={aviso.ok ? "text-sm text-ok-fg" : "text-sm text-critical-fg"}
          >
            {aviso.texto}
          </p>
        ) : null}
      </div>
    </form>
  );
}

const COLUMNS = ["colText", "colStatus", "colFrom", "colTo", "colActions"] as const;

function MessageList({ spaceId, nodeId }: { spaceId: string; nodeId: string }) {
  const cliente = useQueryClient();
  const clave = ["devices", "screen", spaceId];
  const lista = useQuery({
    queryKey: clave,
    queryFn: ({ signal }) => listDisplayMessages(spaceId, { signal }),
    staleTime: 0,
    refetchInterval: 15_000,
  });
  const cancelar = useMutation({
    mutationFn: (id: string) => cancelDisplayMessage(spaceId, id),
    onSettled: () => void cliente.invalidateQueries({ queryKey: clave }),
  });
  if (lista.isPending) return <Skeleton className="h-24" />;
  if (lista.isError)
    return (
      <p role="alert" className="flex flex-wrap items-center gap-2 text-sm text-critical-fg">
        {t("devices.screen.loadError")}
        <Button variant="ghost" onClick={() => void lista.refetch()}>
          {t("state.retry")}
        </Button>
      </p>
    );
  const filas = lista.data.items.filter((m) => m.node_id === null || m.node_id === nodeId);
  if (filas.length === 0)
    return (
      <EmptyState icon={MonitorSmartphone} title={t("devices.screen.empty")} hint={t("devices.screen.emptyHint")} />
    );
  return (
    <div className="overflow-x-auto rounded-card border border-border bg-surface">
      <table className="w-full border-collapse text-sm">
        <caption className="sr-only">{t("devices.screen.caption")}</caption>
        <thead className="bg-sunken text-left text-xs text-fg-2">
          <tr className="h-(--row-h)">
            {COLUMNS.map((k) => (
              <th key={k} scope="col" className="px-2 font-medium">
                {t(`devices.screen.${k}` as Key)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {filas.map((m) => (
            <tr key={m.display_message_id} className="h-(--row-h) border-t border-border">
              <td className="max-w-48 truncate px-2 text-fg" title={m.text}>
                {m.text}
                {m.style ? (
                  <span className="ml-1 text-xs text-fg-2">{t(`devices.screen.styleOpt.${m.style}` as Key)}</span>
                ) : null}
                {m.node_id === null ? (
                  <span className="ml-1 text-xs text-fg-2">{t("devices.screen.forAll")}</span>
                ) : null}
              </td>
              <td className="px-2">
                <Badge tone={STATUS_TONE[m.status]}>{t(`devices.screen.status.${m.status}` as Key)}</Badge>
              </td>
              <td className="num px-2 whitespace-nowrap text-fg-2">{formatTime(m.starts_at)}</td>
              <td className="num px-2 whitespace-nowrap text-fg-2">{formatTime(m.ends_at)}</td>
              <td className="px-2 text-right">
                {m.status === "scheduled" || m.status === "active" ? (
                  <Button
                    variant="ghost"
                    disabled={cancelar.isPending}
                    onClick={() => cancelar.mutate(m.display_message_id)}
                  >
                    <X size={14} aria-hidden="true" />
                    {t("devices.screen.cancel")}
                  </Button>
                ) : null}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function ScreenTab({ node }: { node: DeviceNode }) {
  if (!node.space_id)
    return (
      <EmptyState icon={MonitorSmartphone} title={t("devices.screen.noSpace")} hint={t("devices.screen.noSpaceHint")} />
    );
  return (
    <div className="flex flex-col gap-3">
      <p className="text-sm text-fg-2">{t("devices.screen.intro")}</p>
      <MessageForm node={node} spaceId={node.space_id} />
      <h3 className="text-base font-semibold text-fg">{t("devices.screen.listTitle")}</h3>
      <MessageList spaceId={node.space_id} nodeId={node.node_id} />
    </div>
  );
}
