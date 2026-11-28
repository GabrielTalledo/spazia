// Preferencias de correo por tipo (FE-202): todo activado por defecto; las alertas críticas no se pueden desactivar y el
// parte diario solo lo ven operador y administrador. El correo sigue exigiendo el permiso vigente (FE-30).
import { useId } from "react";
import { useMe } from "../../app/useSession";
import { t, type Key } from "../../i18n";
import type { NotificationSettings } from "./api";
import { useSaveSettings } from "./hooks";
import { emailKindRows, type EmailKind } from "./model";
import { Switch, Toast } from "./parts";

function Row({
  kind,
  enabled,
  configurable,
  busy,
  onChange,
}: {
  kind: EmailKind;
  enabled: boolean;
  configurable: boolean;
  busy: boolean;
  onChange: (v: boolean) => void;
}) {
  const ayuda = useId();
  return (
    <li className="flex items-start justify-between gap-3 border-b border-border py-1.5 last:border-0">
      <div className="min-w-0">
        <p className="text-sm text-fg">{t(`notif.email.${camel(kind)}` as Key)}</p>
        <p id={ayuda} className="text-xs text-fg-2">
          {t((configurable ? `notif.email.${camel(kind)}.hint` : "notif.email.locked") as Key)}
        </p>
      </div>
      <Switch
        checked={enabled}
        onChange={onChange}
        label={t("notif.email.label", { kind: t(`notif.email.${camel(kind)}` as Key) })}
        describedBy={ayuda}
        disabled={busy || !configurable}
      />
    </li>
  );
}

const camel = (s: string) => s.replace(/_([a-z])/g, (_, c: string) => c.toUpperCase());
export function EmailKinds({ settings, consent }: { settings: NotificationSettings; consent: boolean }) {
  const { role } = useMe();
  const guardar = useSaveSettings();
  const filas = emailKindRows(settings.email_kinds, role !== "user");
  return (
    <fieldset className="min-w-0">
      <legend className="text-sm font-medium text-fg">{t("notif.email.title")}</legend>
      {consent ? null : <p className="text-xs text-fg-2">{t("notif.email.needsConsent")}</p>}
      <ul>
        {filas.map((f) => (
          <Row
            key={f.kind}
            {...f}
            busy={guardar.isPending}
            onChange={(enabled) => guardar.mutate({ email_kinds: [{ kind: f.kind, enabled }] })}
          />
        ))}
      </ul>
      <Toast
        text={guardar.isError ? t("notif.error.action") : guardar.isSuccess ? t("notif.email.saved") : null}
        error={guardar.isError}
      />
    </fieldset>
  );
}
