// Formulario de una regla de destinatarios (FE-108): etapa, severidad mínima, rol o persona, canal, silencio y activación,
// con validación en línea; las alertas altas ignoran el silencio y el formulario lo dice en vez de ofrecerlo.
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { describedBy, Field, FIELD } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { RecipientRule, UserAdmin } from "./api";
import { CHANNEL, SEVERITY, STAGE, TARGET, validateRule, type RuleErrors } from "./model";
import { Switch } from "./parts";

export function RuleForm({
  initial,
  people,
  busy,
  onSave,
  onCancel,
}: {
  initial: RecipientRule;
  people: UserAdmin[] | null;
  busy: boolean;
  onSave: (r: RecipientRule) => void;
  onCancel: () => void;
}) {
  const id = useId();
  const [r, setR] = useState(initial);
  const [porPersona, setPorPersona] = useState(Boolean(initial.target_user_id));
  const [errores, setErrores] = useState<RuleErrors>({});
  const cambiar = (c: Partial<RecipientRule>) => setR((x) => ({ ...x, ...c }));
  const alta = r.min_severity === "high";
  const candidatas = (people ?? []).filter((p) => p.role === r.target_role && p.status !== "disabled");
  const enviar = () => {
    const e = validateRule(r, porPersona);
    setErrores(e);
    if (Object.keys(e).length === 0) onSave(porPersona ? r : { ...r, target_user_id: null });
  };
  return (
    <form
      aria-labelledby={`${id}-t`}
      onSubmit={(e) => {
        e.preventDefault();
        enviar();
      }}
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0 motion-reduce:transition-none"
    >
      <h3 id={`${id}-t`} className="text-base font-semibold text-fg">
        {t(initial.recipient_rule_id ? "notif.rules.form.edit" : "notif.rules.form.new")}
      </h3>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field id={`${id}-st`} label={t("notif.rules.form.stage")} hint={t("notif.rules.form.stageHint")}>
          <NativeSelect
            id={`${id}-st`}
            aria-describedby={describedBy(`${id}-st`, true, false)}
            value={r.stage}
            onChange={(e) => cambiar({ stage: e.target.value as RecipientRule["stage"] })}
          >
            {(["initial", "escalation"] as const).map((s) => (
              <option key={s} value={s}>
                {t(STAGE[s])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id={`${id}-sv`} label={t("notif.rules.form.severity")}>
          <NativeSelect
            id={`${id}-sv`}
            value={r.min_severity}
            onChange={(e) => cambiar({ min_severity: e.target.value as RecipientRule["min_severity"] })}
          >
            {(["low", "medium", "high"] as const).map((s) => (
              <option key={s} value={s}>
                {t(SEVERITY[s].key)}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id={`${id}-rl`} label={t("notif.rules.form.role")}>
          <NativeSelect
            id={`${id}-rl`}
            value={r.target_role}
            onChange={(e) =>
              cambiar({ target_role: e.target.value as RecipientRule["target_role"], target_user_id: null })
            }
          >
            {(["operator", "admin"] as const).map((s) => (
              <option key={s} value={s}>
                {t(TARGET[s])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id={`${id}-ch`} label={t("notif.rules.form.channel")} hint={t("notif.rules.form.channelHint")}>
          <NativeSelect
            id={`${id}-ch`}
            aria-describedby={describedBy(`${id}-ch`, true, false)}
            value={r.channel}
            onChange={(e) => cambiar({ channel: e.target.value as RecipientRule["channel"] })}
          >
            {(["platform", "email"] as const).map((s) => (
              <option key={s} value={s}>
                {t(CHANNEL[s])}
              </option>
            ))}
          </NativeSelect>
        </Field>
      </div>
      {people ? (
        <div className="grid gap-2">
          <label className="flex items-center gap-2 text-sm text-fg">
            <input
              type="checkbox"
              checked={porPersona}
              onChange={(e) => setPorPersona(e.target.checked)}
              className="size-4 accent-(--accent)"
            />
            {t("notif.rules.form.byPerson")}
          </label>
          {porPersona ? (
            <Field
              id={`${id}-pp`}
              label={t("notif.rules.form.person")}
              hint={t("notif.rules.form.personHint")}
              error={errores.person ?? null}
            >
              <NativeSelect
                id={`${id}-pp`}
                aria-invalid={Boolean(errores.person)}
                aria-describedby={describedBy(`${id}-pp`, true, Boolean(errores.person))}
                value={r.target_user_id ?? ""}
                onChange={(e) => cambiar({ target_user_id: e.target.value || null })}
              >
                <option value="">{t("notif.rules.form.personChoose")}</option>
                {candidatas.map((p) => (
                  <option key={p.user_id} value={p.user_id}>
                    {p.display_name}
                  </option>
                ))}
              </NativeSelect>
            </Field>
          ) : null}
        </div>
      ) : null}
      <div className="grid gap-2">
        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0">
            <p className="text-sm font-medium text-fg">{t("notif.rules.form.quiet")}</p>
            <p id={`${id}-qh`} className="text-xs text-fg-3">
              {t(alta ? "notif.quiet.never" : "notif.rules.form.quietHint")}
            </p>
          </div>
          <Switch
            checked={!alta && r.quiet_enabled !== false}
            onChange={(v) => cambiar({ quiet_enabled: v })}
            label={t("notif.rules.form.quiet")}
            describedBy={`${id}-qh`}
            disabled={alta}
          />
        </div>
        {!alta && r.quiet_enabled !== false ? (
          <div className="grid grid-cols-2 gap-3">
            {(["quiet_start", "quiet_end"] as const).map((campo) => (
              <Field
                key={campo}
                id={`${id}-${campo}`}
                label={t(campo === "quiet_start" ? "notif.rules.form.quietStart" : "notif.rules.form.quietEnd")}
                error={campo === "quiet_end" ? (errores.quiet ?? null) : null}
              >
                <input
                  id={`${id}-${campo}`}
                  type="time"
                  className={FIELD}
                  aria-invalid={Boolean(errores.quiet)}
                  aria-describedby={
                    campo === "quiet_end" ? describedBy(`${id}-${campo}`, false, Boolean(errores.quiet)) : undefined
                  }
                  value={r[campo] ?? ""}
                  onChange={(e) => cambiar({ [campo]: e.target.value })}
                />
              </Field>
            ))}
          </div>
        ) : null}
      </div>
      <div className="flex items-center justify-between gap-3">
        <span className="text-sm font-medium text-fg">{t("notif.rules.form.enabled")}</span>
        <Switch checked={r.enabled} onChange={(v) => cambiar({ enabled: v })} label={t("notif.rules.form.enabled")} />
      </div>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={busy}>
          {t("notif.rules.form.save")}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t("notif.rules.form.cancel")}
        </Button>
      </div>
    </form>
  );
}
