// Órdenes del nodo (RF-04, FE-56, FE-100, INV-08): envío con confirmación para las que interrumpen y registro con su vigencia;
// el reenvío conserva la misma orden (hasta 3 veces, solo mientras vige) y el registro es de solo lectura (FE-61).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Info, RotateCw } from "lucide-react";
import { useState } from "react";
import { Badge, type BadgeTone } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import {
  WriteError,
  listCommands,
  resendCommand,
  sendCommand,
  type CommandType,
  type DeviceCommand,
  type DeviceNode,
} from "./api";
import { useNow } from "./hooks";
import { formatTime } from "./model";
import { useCommandAuthors, type Author } from "./useCommandAuthors";

const SENDABLE: CommandType[] = ["sync_time", "flush_queue", "clear_display", "play_sound", "restart_service"];
const MAX_RESENDS = 3;
const STATE_TONE: Record<string, BadgeTone> = {
  created: "nodata",
  sent: "accent",
  received: "accent",
  executing: "accent",
  succeeded: "ok",
  failed: "critical",
  expired: "warn",
};
/** Reenviar solo aplica mientras la orden espera al nodo y le quedan reenvíos (INV-08). */
export const canResend = (c: Pick<DeviceCommand, "state" | "attempts" | "expires_at">, ahora: number) =>
  (c.state === "created" || c.state === "sent") &&
  (c.attempts ?? 1) - 1 < MAX_RESENDS &&
  new Date(c.expires_at).getTime() > ahora;
const KNOWN = new Set<string>([
  ...SENDABLE,
  "display_message",
  "play_sound",
  "run_validation_capture",
  "capture_config_image",
]);
const cmdLabel = (tipo: string) => t((KNOWN.has(tipo) ? `devices.cmd.${tipo}` : "devices.events.other") as Key);
const TERMINAL = new Set(["succeeded", "failed", "expired"]);
const authorText = (a: Author) =>
  a.kind === "person" ? a.name : t(a.kind === "platform" ? "devices.orders.byPlatform" : "devices.orders.byUnknown");

/** Vigencia legible: «vence en 40 s», «vence en 4 min» o «Vencida» (INV-08). */
export function validity(c: Pick<DeviceCommand, "state" | "expires_at">, ahora: number): string {
  if (c.state === "expired") return t("devices.orders.expired");
  if (TERMINAL.has(c.state)) return "—";
  const s = Math.round((new Date(c.expires_at).getTime() - ahora) / 1000);
  if (s <= 0) return t("devices.orders.expired");
  return s < 90 ? t("devices.orders.expiresIn", { n: s }) : t("devices.orders.expiresInMin", { n: Math.round(s / 60) });
}

export function OrdersPanel({ node, admin }: { node: DeviceNode; admin: boolean }) {
  const cliente = useQueryClient();
  const ahora = useNow(5_000);
  const [tipo, setTipo] = useState<CommandType>("sync_time");
  const [confirmando, setConfirmando] = useState(false);
  const [aviso, setAviso] = useState<{ ok: boolean; texto: string } | null>(null);
  const clave = ["devices", "commands", node.node_id];
  const lista = useQuery({
    queryKey: clave,
    queryFn: ({ signal }) => listCommands(node.node_id, { signal }),
    staleTime: 0,
    refetchInterval: 10_000,
  });
  const enviar = useMutation({
    mutationFn: () => sendCommand(node.node_id, node.space_id, admin, tipo),
    onSuccess: () => {
      setAviso({ ok: true, texto: t("devices.orders.sent") });
      void cliente.invalidateQueries({ queryKey: clave });
    },
    onError: () => setAviso({ ok: false, texto: t("devices.orders.error") }),
    onSettled: () => setConfirmando(false),
  });
  const reenviar = useMutation({
    mutationFn: (commandId: string) => resendCommand(node.node_id, node.space_id, admin, commandId),
    onSuccess: () => setAviso({ ok: true, texto: t("devices.orders.resent") }),
    onError: (e) =>
      setAviso({
        ok: false,
        texto: t(e instanceof WriteError && e.status === 409 ? "devices.orders.resendRefused" : "devices.orders.error"),
      }),
    onSettled: () => void cliente.invalidateQueries({ queryKey: clave }),
  });
  const ordenes = lista.data?.items ?? [];
  // La autoría solo se consulta si hay órdenes que mostrar (evita lecturas inútiles del registro).
  const autor = useCommandAuthors(admin && ordenes.length > 0);
  return (
    <section className="flex flex-col gap-2" aria-labelledby="ord-title">
      <h3 id="ord-title" className="text-base font-semibold text-fg">
        {t("devices.orders.title")}
      </h3>
      <form
        className="flex flex-wrap items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          setAviso(null);
          if (tipo === "restart_service") setConfirmando(true);
          else enviar.mutate();
        }}
      >
        <label className="flex flex-col gap-1 text-sm text-fg-2">
          {t("devices.orders.type")}
          <select
            value={tipo}
            onChange={(e) => {
              setTipo(e.target.value as CommandType);
              setConfirmando(false);
            }}
            className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
          >
            {SENDABLE.map((c) => (
              <option key={c} value={c}>
                {t(`devices.cmd.${c}` as Key)}
              </option>
            ))}
          </select>
        </label>
        <Button type="submit" disabled={enviar.isPending}>
          {t("devices.orders.submit")}
        </Button>
      </form>
      {confirmando ? (
        <div
          role="alertdialog"
          aria-label={t("devices.orders.confirmRestart")}
          className="flex flex-wrap items-center gap-2 rounded-card border border-warn bg-warn-bg p-2"
        >
          <p className="text-sm text-warn-fg">{t("devices.orders.confirmRestart")}</p>
          <Button onClick={() => enviar.mutate()}>{t("devices.orders.yes")}</Button>
          <Button variant="ghost" onClick={() => setConfirmando(false)}>
            {t("devices.orders.no")}
          </Button>
        </div>
      ) : null}
      {lista.isError ? <p className="text-sm text-critical-fg">{t("devices.orders.loadError")}</p> : null}
      {aviso ? (
        <p role="status" className={aviso.ok ? "text-sm text-ok-fg" : "text-sm text-critical-fg"}>
          {aviso.texto}
        </p>
      ) : null}
      {ordenes.length === 0 ? (
        <p className="text-sm text-fg-2">{t("devices.orders.empty")}</p>
      ) : (
        <div className="overflow-x-auto rounded-card border border-border bg-surface">
          <table className="w-full border-collapse text-sm">
            <caption className="sr-only">{t("devices.orders.caption")}</caption>
            <thead className="bg-sunken text-left text-xs text-fg-2">
              <tr className="h-(--row-h)">
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colType")}
                </th>
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colState")}
                </th>
                {admin ? (
                  <th scope="col" className="px-2 font-medium">
                    {t("devices.orders.colBy")}
                  </th>
                ) : null}
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colSent")}
                </th>
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colValid")}
                </th>
                <th scope="col" className="px-2 text-right font-medium">
                  {t("devices.orders.colActions")}
                </th>
              </tr>
            </thead>
            <tbody>
              {ordenes.map((c) => (
                <tr key={c.command_id} className="h-(--row-h) border-t border-border hover:bg-sunken">
                  <td className="px-2">{cmdLabel(c.type)}</td>
                  <td className="px-2 whitespace-nowrap">
                    <Badge tone={STATE_TONE[c.state] ?? "nodata"}>{t(`devices.cmdState.${c.state}` as Key)}</Badge>
                    {(c.attempts ?? 1) > 1 ? (
                      <span className="num ml-1 text-xs text-fg-2">
                        {t("devices.orders.attempts", { n: (c.attempts ?? 1) - 1, max: MAX_RESENDS })}
                      </span>
                    ) : null}
                  </td>
                  {admin ? (
                    <td className="max-w-40 truncate px-2 text-fg-2">{authorText(autor(c.command_id))}</td>
                  ) : null}
                  <td className="num px-2 whitespace-nowrap text-fg-2">{formatTime(c.created_at)}</td>
                  <td
                    className="num px-2 whitespace-nowrap text-fg-2"
                    title={c.state === "expired" ? t("devices.orders.expiredHint") : undefined}
                  >
                    {validity(c, ahora)}
                  </td>
                  <td className="px-2 text-right">
                    {canResend(c, ahora) ? (
                      <Button
                        variant="ghost"
                        disabled={reenviar.isPending}
                        onClick={() => {
                          setAviso(null);
                          reenviar.mutate(c.command_id);
                        }}
                      >
                        <RotateCw size={14} aria-hidden="true" />
                        {t("devices.orders.resend")}
                      </Button>
                    ) : c.state === "failed" ? (
                      <span className="text-xs text-fg-2">{t("devices.orders.failedHint")}</span>
                    ) : null}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="flex items-start gap-1 text-xs text-fg-2">
        <Info size={14} aria-hidden="true" className="mt-px shrink-0" />
        {t("devices.orders.immutable")}
      </p>
    </section>
  );
}
