// Preferencias de canal y consentimiento (FE-30, DLT-015): sin canal elegido rige la plataforma; el correo exige permiso
// vigente, que se registra con fecha y versión del aviso, y su retiro devuelve los avisos a la plataforma. El operador
// suma debajo el vínculo de Telegram (FE-37).
import { History, MailCheck } from "lucide-react";
import { useId, useState } from "react";
import { useMe } from "../../app/useSession";
import { OptionGroup } from "../identity/OptionGroup";
import { EmailKinds } from "./EmailKinds";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import type { Channel } from "./api";
import { useConsents, useSaveSettings, useSettings } from "./hooks";
import { notificationsMessages } from "./messages";
import { CHANNEL, CONSENT_NOTICE_VERSION, effectiveChannel, emailConsent } from "./model";
import { Module, Switch, Toast } from "./parts";
import { TelegramCard } from "./TelegramCard";

registerMessages(notificationsMessages);

const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeStyle: "short" });

export function ChannelCard() {
  const { role } = useMe();
  const ajustes = useSettings();
  const guardar = useSaveSettings();
  const [historial, setHistorial] = useState(false);
  const consentimientos = useConsents(historial);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const ayuda = useId();
  const s = ajustes.data;
  const permiso = emailConsent(s);
  const conPermiso = Boolean(permiso?.granted);
  const ok = (key: "notif.channel.saved" | "notif.consent.saved") => () => setAviso({ text: t(key) });
  const fallo = () => setAviso({ text: t("notif.error.action"), error: true });

  const elegir = (c: Channel) => {
    if (c === "email" && !conPermiso) return setAviso({ text: t("notif.channel.needsConsent"), error: true });
    guardar.mutate({ preferred_channel: c }, { onSuccess: ok("notif.channel.saved"), onError: fallo });
  };
  const decidir = (granted: boolean) =>
    guardar.mutate(
      {
        consent: { channel: "email", granted, notice_version: CONSENT_NOTICE_VERSION },
        ...(granted ? {} : { preferred_channel: "platform" as const }),
      },
      { onSuccess: ok("notif.consent.saved"), onError: fallo },
    );

  const channel = (
    <Module title={t("notif.channel.title")} hint={t("notif.channel.hint")} icon={MailCheck}>
      {ajustes.status === "pending" ? (
        <div aria-hidden="true" className="grid gap-2">
          <Skeleton className="h-12" />
          <Skeleton className="h-8" />
        </div>
      ) : ajustes.status === "error" ? (
        <Toast text={t("notif.error.hint")} error />
      ) : (
        <>
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <p className="text-sm font-medium text-fg">{t("notif.consent.label")}</p>
              <p id={ayuda} className="text-xs text-fg-3">
                {permiso
                  ? t(permiso.granted ? "notif.consent.granted" : "notif.consent.revoked", {
                      date: FECHA.format(new Date(permiso.decided_at)),
                    })
                  : t("notif.consent.never")}
              </p>
            </div>
            <Switch
              checked={conPermiso}
              onChange={decidir}
              label={t("notif.consent.label")}
              describedBy={ayuda}
              disabled={guardar.isPending}
            />
          </div>
          <p className="text-xs text-fg-3">{t("notif.consent.hint")}</p>
          <OptionGroup<Channel>
            label={t("notif.channel.label")}
            value={s?.preferred_channel ?? "platform"}
            onChange={elegir}
            columns={2}
            options={[
              { value: "platform", label: t(CHANNEL.platform), hint: t("notif.channel.platformHint") },
              { value: "email", label: t(CHANNEL.email), hint: t("notif.channel.emailHint") },
            ]}
          />
          <p className="text-xs text-fg-2">
            {t("notif.channel.effective", { channel: t(CHANNEL[effectiveChannel(s)]) })}
          </p>
          {s ? <EmailKinds settings={s} consent={conPermiso} /> : null}
          <Toast text={aviso?.text ?? null} error={aviso?.error} />
          <details onToggle={(e) => setHistorial(e.currentTarget.open)} className="group text-sm">
            <summary className="flex cursor-pointer items-center gap-1 rounded-control text-fg-2 hover:text-fg">
              <History size={14} aria-hidden="true" />
              {t("notif.consent.history")}
            </summary>
            {consentimientos.data ? (
              consentimientos.data.items.length ? (
                <ul className="mt-2 grid gap-1">
                  {consentimientos.data.items.map((c) => (
                    <li key={c.decided_at} className="flex justify-between gap-2 text-xs text-fg-2">
                      <span>{t(c.granted ? "notif.consent.row.granted" : "notif.consent.row.revoked")}</span>
                      <span className="num">{FECHA.format(new Date(c.decided_at))}</span>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="mt-2 text-xs text-fg-3">{t("notif.consent.historyEmpty")}</p>
              )
            ) : historial ? (
              <Skeleton className="mt-2 h-6" />
            ) : null}
          </details>
        </>
      )}
    </Module>
  );
  // El vínculo de Telegram es solo del operador (FE-37).
  return role === "operator" ? (
    <>
      {channel}
      <TelegramCard />
    </>
  ) : (
    channel
  );
}
