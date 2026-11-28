// Ficha de un webhook (FE-88, SPEC-022 R13, R16, R17, R19): pausa o reactivación, comprobación de conexión, cambio de
// secreto, edición, borrado y sus entregas. Base: VersionSummary y RolloutPanel de modelos (ficha con acciones y estado).
import { useQueryClient } from "@tanstack/react-query";
import { History, KeyRound, Pencil, Play, Radio, Trash2, TriangleAlert, Webhook as WebhookIcon } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Switch, Toast } from "../notifications/parts";
import { deleteWebhook, pingWebhook, rotateSecret, updateWebhook, type Webhook } from "./api";
import { Deliveries } from "./Deliveries";
import { formatInt, formatWhen } from "./format";
import { ikeys } from "./hooks";
import { EVENT_KEY, HOOK_KEY, HOOK_TONE, actionError, hostOf } from "./model";
import { ConfirmDialog, Fact } from "./parts";

type Confirmar = "rotate" | "delete" | null;

interface Props {
  hook: Webhook;
  space: string;
  run: <T>(accion: () => Promise<T>) => Promise<T>;
  onEdit: () => void;
  onSecret: (secret: string) => void;
  onDeleted: () => void;
}

export function HookDetail({ hook, space, run, onEdit, onSecret, onDeleted }: Props) {
  const cliente = useQueryClient();
  const [confirmar, setConfirmar] = useState<Confirmar>(null);
  const [aviso, setAviso] = useState<{ key: Key; error?: boolean } | null>(null);
  const [ocupado, setOcupado] = useState(false);
  const id = hook.webhook_id ?? "";
  const host = hostOf(hook.url);
  const detenido = hook.status === "disabled";
  const activo = hook.status === "active";

  const accion = async (hacer: () => Promise<unknown>, hecho: Key | null, conflicto?: Key) => {
    setOcupado(true);
    setAviso(null);
    try {
      await hacer();
      if (hecho) setAviso({ key: hecho });
    } catch (e) {
      if (!(e instanceof TotpCancelled)) setAviso({ key: actionError(e, conflicto), error: true });
    } finally {
      setOcupado(false);
      await cliente.invalidateQueries({ queryKey: ikeys.hooks(space) });
    }
  };

  const estado = (status: Webhook["status"]) =>
    void accion(
      () =>
        run(() =>
          updateWebhook(space, id, {
            url: hook.url,
            event_types: hook.event_types,
            status,
            ...(hook.description ? { description: hook.description } : {}),
          }),
        ),
      "apiadm.hook.saved",
    );
  const comprobar = () =>
    void accion(
      async () => {
        await pingWebhook(space, id);
        await cliente.invalidateQueries({ queryKey: ikeys.deliveries(space, id) });
      },
      "apiadm.hook.pingDone",
      "apiadm.hook.pingBlocked",
    );
  const rotar = () => void accion(async () => onSecret((await run(() => rotateSecret(space, id))).secret), null);
  const borrar = () =>
    void accion(
      async () => {
        await run(() => deleteWebhook(space, id));
        onDeleted();
      },
      null,
      "apiadm.hook.deleteBlocked",
    );

  return (
    <div role="group" aria-label={t("apiadm.hook.detail", { host })} className="grid min-w-0 gap-(--gap)">
      <Module
        title={t("apiadm.hook.detail", { host })}
        hint={hook.description}
        icon={WebhookIcon}
        action={<Badge tone={HOOK_TONE[hook.status]}>{t(HOOK_KEY[hook.status])}</Badge>}
      >
        {detenido ? (
          <p className="flex items-start gap-2 rounded-inner bg-critical-bg px-2 py-1.5 text-sm text-critical-fg">
            <TriangleAlert size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
            {t("apiadm.hook.disabledHint")}
          </p>
        ) : null}
        <dl className="grid gap-x-3 gap-y-2 sm:grid-cols-2">
          <Fact label={t("apiadm.col.target")} className="sm:col-span-2">
            <span className="font-mono text-sm break-all">{hook.url}</span>
          </Fact>
          <Fact label={t("apiadm.col.events")}>
            <ul className="flex flex-wrap gap-1">
              {hook.event_types.map((e) => (
                <li key={e}>
                  <Badge tone="outline" dot={false}>
                    {t(EVENT_KEY[e])}
                  </Badge>
                </li>
              ))}
            </ul>
          </Fact>
          <Fact label={t("apiadm.col.failures")}>
            <span className={(hook.consecutive_failures ?? 0) > 0 ? "num text-warn-fg" : "num"}>
              {formatInt(hook.consecutive_failures ?? 0)}
            </span>
          </Fact>
          <Fact label={t("apiadm.hook.created")}>
            <span className="num">{formatWhen(hook.created_at)}</span>
          </Fact>
          <Fact label={t("apiadm.col.last")}>
            <span className="num">{formatWhen(hook.last_delivery_at)}</span>
          </Fact>
        </dl>
        <div className="flex flex-wrap items-center gap-2 border-t border-border pt-3">
          {detenido ? (
            <Button disabled={ocupado} onClick={() => estado("active")}>
              <Play size={14} aria-hidden="true" />
              {t("apiadm.hook.reactivate")}
            </Button>
          ) : (
            <span className="mr-auto inline-flex items-center gap-2 text-sm text-fg">
              <Switch
                checked={activo}
                disabled={ocupado}
                label={t("apiadm.hook.enabled")}
                describedBy="hook-enabled-hint"
                onChange={(v) => estado(v ? "active" : "paused")}
              />
              <span aria-hidden="true">{t("apiadm.hook.enabled")}</span>
              <span id="hook-enabled-hint" className="sr-only">
                {t("apiadm.hook.enabledHint")}
              </span>
            </span>
          )}
          <Button
            variant="outline"
            disabled={ocupado || !activo}
            aria-describedby={activo ? undefined : "hook-ping-why"}
            onClick={comprobar}
          >
            <Radio size={14} aria-hidden="true" />
            {t("apiadm.hook.ping")}
          </Button>
          <Button
            variant="outline"
            disabled={ocupado || detenido}
            aria-describedby={detenido ? "hook-rotate-why" : undefined}
            onClick={() => setConfirmar("rotate")}
          >
            <KeyRound size={14} aria-hidden="true" />
            {t("apiadm.hook.rotate")}
          </Button>
          <Button variant="ghost" disabled={ocupado} onClick={onEdit}>
            <Pencil size={14} aria-hidden="true" />
            {t("apiadm.hook.edit")}
          </Button>
          <Button variant="ghost" disabled={ocupado} onClick={() => setConfirmar("delete")}>
            <Trash2 size={14} aria-hidden="true" />
            {t("apiadm.hook.delete")}
          </Button>
        </div>
        {!activo ? (
          <p id="hook-ping-why" className="text-xs text-fg-3">
            {t("apiadm.hook.pingBlocked")}
          </p>
        ) : null}
        {detenido ? (
          <span id="hook-rotate-why" className="sr-only">
            {t("apiadm.hook.rotateBlocked")}
          </span>
        ) : null}
        <Toast text={aviso ? t(aviso.key) : null} error={aviso?.error} collapse />
      </Module>
      <Module title={t("apiadm.dl.title")} hint={t("apiadm.dl.hint")} icon={History}>
        <Deliveries space={space} hook={id} />
      </Module>
      <ConfirmDialog
        open={confirmar === "rotate"}
        title={t("apiadm.hook.rotateTitle")}
        hint={t("apiadm.hook.rotateHint")}
        confirm={t("apiadm.hook.rotate")}
        onConfirm={rotar}
        onClose={() => setConfirmar(null)}
      />
      <ConfirmDialog
        open={confirmar === "delete"}
        title={t("apiadm.hook.deleteTitle")}
        hint={t("apiadm.hook.deleteHint")}
        confirm={t("apiadm.hook.delete")}
        onConfirm={borrar}
        onClose={() => setConfirmar(null)}
      />
    </div>
  );
}
