// Vínculo opcional con Telegram para el operador: código de un uso, apertura del chat, espera de la confirmación y
// desvinculación (FE-37, D-17). Base: la tarjeta de canal; el `SessionCard` del MVP inspiró el estado con su acción.
import { Check, Copy, ExternalLink, Send } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { ConfirmDialog } from "../comms/ConfirmDialog";
import { notificationsMessages } from "./messages";
import { Module, Toast } from "./parts";
import { telegramFailure, useTelegram, useTelegramActions, type TelegramLinkCode } from "./telegram";

registerMessages(notificationsMessages);

/** Vigencia del código de vinculación (FE-37, SPEC-026). */
const CODE_MINUTES = 10;

const SINCE = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "America/Lima" });

function Code({ code, now, onCheck }: { code: TelegramLinkCode; now: number; onCheck: () => void }) {
  const [copied, setCopied] = useState(false);
  // El reloj avanza cada 5 s: el tope evita anunciar más minutos que la vigencia del código.
  const minutes = Math.min(CODE_MINUTES, Math.max(1, Math.ceil((Date.parse(code.expires_at) - now) / 60_000)));
  const copy = () => void navigator.clipboard?.writeText(code.code).then(() => setCopied(true));
  return (
    <div className="motion-fade grid gap-2 rounded-control bg-sunken p-2 starting:translate-y-1 starting:opacity-0">
      <p className="text-sm text-fg">{t("notif.telegram.steps")}</p>
      <div className="flex items-center gap-2">
        <code className="num min-w-0 flex-1 rounded-control border border-border bg-surface px-2 py-1 text-base font-semibold break-all text-fg">
          {code.code}
        </code>
        <Button variant="ghost" size="icon" aria-label={t("notif.telegram.copy")} onClick={copy}>
          {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
        </Button>
      </div>
      <p role="status" className="num text-xs text-fg-2">
        {t(copied ? "notif.telegram.copied" : "notif.telegram.expires", { minutes })}
      </p>
      <div className="flex flex-wrap gap-2">
        <Button asChild>
          <a href={code.deep_link} target="_blank" rel="noopener noreferrer">
            <ExternalLink size={14} aria-hidden="true" />
            {t("notif.telegram.open")}
          </a>
        </Button>
        <Button variant="outline" onClick={onCheck}>
          {t("notif.telegram.check")}
        </Button>
      </div>
    </div>
  );
}

export function TelegramCard() {
  const [code, setCode] = useState<TelegramLinkCode | null>(null);
  const [confirm, setConfirm] = useState(false);
  const now = useNow(5000);
  const active = code && Date.parse(code.expires_at) > now ? code : null;
  const link = useTelegram(Boolean(active));
  const { generate, unlink } = useTelegramActions();
  const data = link.data;
  const error = generate.error ?? unlink.error;
  const create = () => generate.mutate(undefined, { onSuccess: setCode });
  const remove = () => {
    setConfirm(false);
    unlink.mutate(undefined, { onSuccess: () => setCode(null) });
  };

  const body = () => {
    if (link.status === "pending") return <Skeleton className="h-16" />;
    if (!data) return <Toast text={t("notif.error.hint")} error />;
    if (data.linked)
      return (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="text-sm text-fg">
            {data.linked_at
              ? t("notif.telegram.since", { date: SINCE.format(new Date(data.linked_at)) })
              : t("notif.telegram.linked")}
          </p>
          <Button variant="outline" disabled={unlink.isPending} onClick={() => setConfirm(true)}>
            {t("notif.telegram.unlink")}
          </Button>
        </div>
      );
    if (!data.channel_enabled) return <p className="text-sm text-fg-2">{t("notif.telegram.off")}</p>;
    if (active) return <Code key={active.code} code={active} now={now} onCheck={() => void link.refetch()} />;
    return (
      <div className="grid justify-items-start gap-2">
        {code ? <p className="text-sm text-fg-2">{t("notif.telegram.expired")}</p> : null}
        <Button disabled={generate.isPending} onClick={create}>
          {t("notif.telegram.generate")}
        </Button>
      </div>
    );
  };

  return (
    <Module
      title={t("notif.telegram.title")}
      hint={t("notif.telegram.hint")}
      icon={Send}
      action={data?.linked ? <Badge tone="ok">{t("notif.telegram.linked")}</Badge> : undefined}
    >
      {body()}
      <p className="text-xs text-fg-3">{t("notif.telegram.privacy")}</p>
      <Toast text={error ? t(telegramFailure(error)) : null} error collapse />
      <ConfirmDialog
        open={confirm}
        heading={t("notif.telegram.confirm")}
        detail={t("notif.telegram.confirmHint")}
        back={t("notif.telegram.keep")}
        action={t("notif.telegram.unlink")}
        onClose={() => setConfirm(false)}
        onConfirm={remove}
      />
    </Module>
  );
}
