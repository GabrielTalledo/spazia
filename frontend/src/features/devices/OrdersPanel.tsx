// Órdenes del nodo (RF-04, INV-08): envío con confirmación para las que interrumpen y lista con su vigencia;
// una orden vencida se muestra como «Vencida» y nunca se ofrece reenviarla como la misma.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { listCommands, sendCommand, type CommandType, type DeviceCommand, type DeviceNode } from "./api";
import { useNow } from "./hooks";
import { formatTime } from "./model";

const SENDABLE: CommandType[] = ["sync_time", "flush_queue", "clear_display", "restart_service"];
const KNOWN = new Set<string>([...SENDABLE, "display_message", "play_sound", "run_validation_capture"]);
const cmdLabel = (tipo: string) => t((KNOWN.has(tipo) ? `devices.cmd.${tipo}` : "devices.events.other") as Key);
const TERMINAL = new Set(["succeeded", "failed", "expired"]);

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
  const ordenes = lista.data?.items ?? [];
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
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colSent")}
                </th>
                <th scope="col" className="px-2 font-medium">
                  {t("devices.orders.colValid")}
                </th>
              </tr>
            </thead>
            <tbody>
              {ordenes.map((c) => (
                <tr key={c.command_id} className="h-(--row-h) border-t border-border">
                  <td className="px-2">{cmdLabel(c.type)}</td>
                  <td className={c.state === "expired" ? "px-2 text-nodata-fg" : "px-2"}>
                    {t(`devices.cmdState.${c.state}` as Key)}
                  </td>
                  <td className="num px-2 whitespace-nowrap text-fg-2">{formatTime(c.created_at)}</td>
                  <td
                    className="num px-2 whitespace-nowrap text-fg-2"
                    title={c.state === "expired" ? t("devices.orders.expiredHint") : undefined}
                  >
                    {validity(c, ahora)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
