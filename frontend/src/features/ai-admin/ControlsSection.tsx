// Cuotas, topes e interruptores de la IA (FE-116, R9, SPEC-019): el administrador los cambia con confirmación de identidad (D-09).
// Base: SettingsForm y AdminControls del panel de IA del MVP, recreados con los tokens; guardar reintenta tras validar el código.
import { Power, SlidersHorizontal } from "lucide-react";
import { useState, type ChangeEvent } from "react";
import { t, type Key } from "../../i18n";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { TotpCancelled, useTotpGuard } from "../identity/TotpDialog";
import { Module, Switch, Toast } from "../notifications/parts";
import type { AssistantSettings, SwitchKey } from "./api";
import { useSaveSettings, useSaveSwitch, useSettings, useSwitches } from "./hooks";
import { draftOf, SWITCH_LABEL, toSettings, type SettingsDraft } from "./model";

type Aviso = { text: string; error?: boolean } | null;
const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg num outline-none focus-visible:border-accent focus-visible:ring-2 focus-visible:ring-(--ring) aria-invalid:border-critical";

const FIELDS: {
  id: keyof SettingsDraft;
  label: Key;
  hint?: Key;
  step: string;
}[] = [
  { id: "user", label: "aiAdmin.controls.dailyUser", hint: "aiAdmin.controls.dailyUserHint", step: "1" },
  { id: "operator", label: "aiAdmin.controls.dailyOperator", step: "1" },
  { id: "admin", label: "aiAdmin.controls.dailyAdmin", step: "1" },
  { id: "monthly", label: "aiAdmin.controls.monthly", step: "0.01" },
  { id: "perQuestion", label: "aiAdmin.controls.perQuestion", step: "0.001" },
  { id: "spaceCap", label: "aiAdmin.controls.spaceCap", step: "0.01" },
  { id: "alert", label: "aiAdmin.controls.alert", step: "1" },
];

function Settings() {
  const q = useSettings();
  if (q.status === "error")
    return (
      <p role="alert" className="text-sm text-critical-fg">
        {t("aiAdmin.controls.loadError")}
      </p>
    );
  if (!q.data) return <Skeleton className="h-48" />;
  return <SettingsForm base={q.data} />;
}

function SettingsForm({ base }: { base: AssistantSettings }) {
  const save = useSaveSettings();
  const guard = useTotpGuard();
  const [draft, setDraft] = useState<SettingsDraft>(() => draftOf(base));
  const [aviso, setAviso] = useState<Aviso>(null);
  const body = toSettings(base, draft);
  const submit = async () => {
    if (!body) return setAviso({ text: t("aiAdmin.controls.invalid"), error: true });
    try {
      const saved = await guard.run(() => save.mutateAsync(body));
      setDraft(draftOf(saved));
      setAviso({ text: t("aiAdmin.controls.saved") });
    } catch (e) {
      if (!(e instanceof TotpCancelled)) setAviso({ text: t("aiAdmin.controls.error"), error: true });
    }
  };
  return (
    <>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
        className="grid gap-3"
      >
        <div className="grid gap-3 sm:grid-cols-2">
          {FIELDS.map((f) => (
            <Field key={f.id} id={`ai-${f.id}`} label={t(f.label)} hint={f.hint ? t(f.hint) : undefined}>
              <input
                id={`ai-${f.id}`}
                inputMode="decimal"
                type="number"
                min={0}
                step={f.step}
                className={INPUT}
                value={draft[f.id]}
                aria-describedby={f.hint ? `ai-${f.id}-hint` : undefined}
                onChange={(e: ChangeEvent<HTMLInputElement>) => setDraft({ ...draft, [f.id]: e.target.value })}
              />
            </Field>
          ))}
        </div>
        <div className="flex items-center gap-3">
          <Button type="submit" disabled={save.isPending}>
            {t(save.isPending ? "aiAdmin.controls.saving" : "aiAdmin.controls.save")}
          </Button>
          <Toast text={aviso?.text ?? null} error={aviso?.error} />
        </div>
      </form>
      {/* Fuera del formulario: el diálogo del segundo factor trae el suyo y no pueden anidarse. */}
      {guard.dialog}
    </>
  );
}

function Switches() {
  const q = useSwitches();
  const save = useSaveSwitch();
  const guard = useTotpGuard();
  const [aviso, setAviso] = useState<Aviso>(null);
  const items = (q.data?.items ?? []).filter((s) => SWITCH_LABEL[s.switch_key] !== null);
  const general = items.find((s) => s.switch_key === "ai");
  const toggle = async (key: SwitchKey, enabled: boolean) => {
    try {
      await guard.run(() => save.mutateAsync({ key, enabled }));
      setAviso({ text: t("aiAdmin.switch.saved") });
    } catch (e) {
      if (!(e instanceof TotpCancelled)) setAviso({ text: t("aiAdmin.switch.error"), error: true });
    }
  };
  if (q.status === "pending") return <Skeleton className="h-32" />;
  return (
    <div className="grid gap-2">
      <ul aria-label={t("aiAdmin.switches.list")} className="divide-y divide-border">
        {items.map((s) => {
          const label = t(SWITCH_LABEL[s.switch_key] ?? "aiAdmin.switchOther");
          const heredado = s.switch_key !== "ai" && s.enabled && !s.effective && general?.enabled === false;
          return (
            <li key={s.switch_key} className="flex items-center gap-3 py-2">
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-medium text-fg">{label}</p>
                <p className="truncate text-xs text-fg-3">
                  {heredado
                    ? t("aiAdmin.switch.inherited")
                    : s.updated_by_name
                      ? t("aiAdmin.switch.updated", { name: s.updated_by_name })
                      : ""}
                </p>
              </div>
              <Badge tone={s.effective ? "ok" : "nodata"}>{t(s.effective ? "aiAdmin.on" : "aiAdmin.off")}</Badge>
              <Switch
                label={label}
                checked={s.enabled}
                disabled={save.isPending}
                onChange={(v) => void toggle(s.switch_key, v)}
              />
            </li>
          );
        })}
      </ul>
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
      {guard.dialog}
    </div>
  );
}

export function ControlsSection() {
  return (
    <div className="grid items-start gap-(--gap) lg:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <Module title={t("aiAdmin.controls.title")} hint={t("aiAdmin.controls.hint")} icon={SlidersHorizontal}>
        <Settings />
      </Module>
      <Module title={t("aiAdmin.switches.title")} hint={t("aiAdmin.switches.hint")} icon={Power}>
        <Switches />
      </Module>
    </div>
  );
}
