// Formulario de una tarea programada (FE-118): tipo según el rol, espacio, frecuencia en lenguaje llano y, para informes,
// periodo y formato. La programación a medida de una tarea existente se conserva salvo que se reemplace.
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { FIELD } from "../bookings/parts";
import { Switch } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { useDraftNotices } from "./hooks";
import type { ScheduledTask, TaskKind, TaskWrite } from "./api";
import {
  DEFAULT_SCHEDULE,
  GLOBAL_ONLY,
  KIND_LABEL,
  SPACE_ONLY,
  WEEKDAYS,
  ZONE,
  kindsFor,
  needsSpace,
  paramsOf,
  scheduleOf,
  toCadence,
  validateTask,
  type Frequency,
  type TaskForm as Form,
} from "./model";

interface Space {
  space_id: string;
  name: string;
}

function initial(task: ScheduledTask | null, spaces: Space[], current: string): Form {
  const params = (task?.params ?? {}) as {
    period?: Form["report"]["period"];
    format?: Form["report"]["format"];
    notice_id?: string;
  };
  const schedule = task ? scheduleOf(task) : DEFAULT_SCHEDULE;
  return {
    kind: task?.kind ?? "report",
    title: task?.title ?? "",
    spaceId: task ? (task.space_id ?? "") : current || spaces[0]?.space_id || "",
    schedule: schedule ?? DEFAULT_SCHEDULE,
    keepCadence: Boolean(task) && !schedule,
    enabled: task?.enabled ?? true,
    report: { period: params.period ?? "weekly", format: params.format ?? "pdf" },
    noticeId: params.notice_id ?? "",
  };
}

export function TaskForm({
  task,
  role,
  spaces,
  currentSpace,
  busy,
  onSave,
  onCancel,
}: {
  task: ScheduledTask | null;
  role: "operator" | "admin";
  spaces: Space[];
  currentSpace: string;
  busy: boolean;
  onSave: (body: TaskWrite) => void;
  onCancel: () => void;
}) {
  const id = useId();
  const [f, setF] = useState(() => initial(task, spaces, currentSpace));
  const [errores, setErrores] = useState<ReturnType<typeof validateTask>>({});
  const cambiar = (c: Partial<Form>) => setF((x) => ({ ...x, ...c }));
  const horario = (c: Partial<Form["schedule"]>) => cambiar({ schedule: { ...f.schedule, ...c } });
  const global = GLOBAL_ONLY.includes(f.kind);
  const obligatorio = needsSpace(f.kind, role);
  const esInforme = f.kind === "report";
  const esAviso = f.kind === "notice";
  const avisos = useDraftNotices(f.spaceId, esAviso);

  const enviar = () => {
    const e = validateTask(f, obligatorio);
    setErrores(e);
    if (Object.keys(e).length) return;
    const enEspacio = !global && f.spaceId !== "";
    const cuerpo: TaskWrite = {
      scope: enEspacio ? "space" : "global",
      space_id: enEspacio ? f.spaceId : null,
      kind: f.kind,
      title: f.title.trim(),
      timezone: task?.timezone ?? ZONE,
      params: paramsOf(f, task?.params as Record<string, unknown> | undefined) as TaskWrite["params"],
      enabled: f.enabled,
    };
    onSave(f.keepCadence ? cuerpo : { ...cuerpo, ...toCadence(f.schedule) });
  };

  return (
    <form
      aria-labelledby={`${id}-t`}
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        enviar();
      }}
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0 motion-reduce:transition-none"
    >
      <h3 id={`${id}-t`} className="text-base font-semibold text-fg">
        {t(task ? "tasks.form.edit" : "tasks.form.new")}
      </h3>
      <Field id={`${id}-k`} label={t("tasks.form.kind")} hint={task ? t("tasks.form.kindLocked") : undefined}>
        <NativeSelect
          id={`${id}-k`}
          aria-describedby={task ? `${id}-k-hint` : undefined}
          disabled={Boolean(task)}
          value={f.kind}
          onChange={(e) => {
            const kind = e.target.value as TaskKind;
            cambiar({ kind, spaceId: GLOBAL_ONLY.includes(kind) ? "" : f.spaceId || spaces[0]?.space_id || "" });
          }}
        >
          {kindsFor(role).map((k) => (
            <option key={k} value={k}>
              {t(KIND_LABEL[k])}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id={`${id}-n`} label={t("tasks.form.title")} hint={t("tasks.form.titleHint")}>
        <input
          id={`${id}-n`}
          className={FIELD}
          maxLength={80}
          aria-invalid={Boolean(errores.title)}
          aria-describedby={`${id}-n-hint`}
          value={f.title}
          onChange={(e) => cambiar({ title: e.target.value })}
        />
        {errores.title ? (
          <p role="alert" className="text-xs text-critical-fg">
            {t(errores.title)}
          </p>
        ) : null}
      </Field>
      {global ? (
        <p className="text-xs text-fg-2">{t("tasks.form.platformOnly")}</p>
      ) : (
        <Field
          id={`${id}-s`}
          label={t("tasks.form.space")}
          hint={SPACE_ONLY.includes(f.kind) ? t("tasks.form.spaceOnly") : undefined}
        >
          <NativeSelect
            id={`${id}-s`}
            disabled={Boolean(task)}
            aria-invalid={Boolean(errores.space)}
            value={f.spaceId}
            onChange={(e) => cambiar({ spaceId: e.target.value, noticeId: "" })}
          >
            {obligatorio ? <option value="">{t("tasks.form.spaceChoose")}</option> : null}
            {obligatorio ? null : <option value="">{t("tasks.platform")}</option>}
            {spaces.map((s) => (
              <option key={s.space_id} value={s.space_id}>
                {s.name}
              </option>
            ))}
          </NativeSelect>
          {errores.space ? (
            <p role="alert" className="text-xs text-critical-fg">
              {t(errores.space)}
            </p>
          ) : null}
        </Field>
      )}
      {f.keepCadence ? (
        <div className="grid gap-2 rounded-control bg-sunken p-2">
          <p className="text-xs text-fg-2">{t("tasks.form.custom")}</p>
          <Button type="button" variant="outline" onClick={() => cambiar({ keepCadence: false })}>
            {t("tasks.form.customReplace")}
          </Button>
        </div>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id={`${id}-f`} label={t("tasks.form.freq")}>
            <NativeSelect
              id={`${id}-f`}
              value={f.schedule.freq}
              onChange={(e) => horario({ freq: e.target.value as Frequency })}
            >
              {(["daily", "weekly", "monthly", "once"] as const).map((q) => (
                <option key={q} value={q}>
                  {t(`tasks.freq.${q}`)}
                </option>
              ))}
            </NativeSelect>
          </Field>
          <Field id={`${id}-h`} label={t("tasks.form.time")}>
            <input
              id={`${id}-h`}
              type="time"
              className={FIELD}
              aria-invalid={Boolean(errores.time)}
              value={f.schedule.time}
              onChange={(e) => horario({ time: e.target.value })}
            />
            {errores.time ? (
              <p role="alert" className="text-xs text-critical-fg">
                {t(errores.time)}
              </p>
            ) : null}
          </Field>
          {f.schedule.freq === "weekly" ? (
            <Field id={`${id}-w`} label={t("tasks.form.weekday")}>
              <NativeSelect
                id={`${id}-w`}
                value={f.schedule.weekday}
                onChange={(e) => horario({ weekday: Number(e.target.value) })}
              >
                {WEEKDAYS.map((d, i) => (
                  <option key={d} value={i}>
                    {t(d)}
                  </option>
                ))}
              </NativeSelect>
            </Field>
          ) : null}
          {f.schedule.freq === "monthly" ? (
            <Field id={`${id}-d`} label={t("tasks.form.monthday")} hint={t("tasks.form.monthdayHint")}>
              <input
                id={`${id}-d`}
                type="number"
                min={1}
                max={28}
                className={FIELD}
                aria-describedby={`${id}-d-hint`}
                value={f.schedule.monthday}
                onChange={(e) => horario({ monthday: Math.min(28, Math.max(1, Number(e.target.value) || 1)) })}
              />
            </Field>
          ) : null}
          {f.schedule.freq === "once" ? (
            <Field id={`${id}-fe`} label={t("tasks.form.date")}>
              <input
                id={`${id}-fe`}
                type="date"
                className={FIELD}
                aria-invalid={Boolean(errores.date)}
                value={f.schedule.date}
                onChange={(e) => horario({ date: e.target.value })}
              />
              {errores.date ? (
                <p role="alert" className="text-xs text-critical-fg">
                  {t(errores.date)}
                </p>
              ) : null}
            </Field>
          ) : null}
        </div>
      )}
      {esAviso ? (
        <Field id={`${id}-a`} label={t("tasks.form.notice")} hint={t("tasks.form.noticeHint")}>
          {f.spaceId === "" ? (
            <p className="text-xs text-fg-2">{t("tasks.err.space")}</p>
          ) : avisos.isPending ? (
            <p role="status" className="text-xs text-fg-2">
              {t("tasks.form.noticeLoading")}
            </p>
          ) : avisos.isError ? (
            <p role="alert" className="text-xs text-critical-fg">
              {t("tasks.form.noticeError")}
            </p>
          ) : avisos.data.length === 0 ? (
            <p role="status" className="rounded-control bg-sunken p-2 text-xs text-fg-2">
              {t("tasks.form.noticeEmpty")}
            </p>
          ) : (
            <NativeSelect
              id={`${id}-a`}
              aria-describedby={`${id}-a-hint`}
              aria-invalid={Boolean(errores.notice)}
              value={f.noticeId}
              onChange={(e) => cambiar({ noticeId: e.target.value })}
            >
              <option value="">{t("tasks.form.noticeChoose")}</option>
              {avisos.data.map((n) => (
                <option key={n.notice_id} value={n.notice_id}>
                  {n.title}
                </option>
              ))}
            </NativeSelect>
          )}
          {errores.notice ? (
            <p role="alert" className="text-xs text-critical-fg">
              {t(errores.notice)}
            </p>
          ) : null}
        </Field>
      ) : null}
      {esInforme ? (
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id={`${id}-p`} label={t("tasks.form.reportPeriod")}>
            <NativeSelect
              id={`${id}-p`}
              value={f.report.period}
              onChange={(e) => cambiar({ report: { ...f.report, period: e.target.value as Form["report"]["period"] } })}
            >
              {(["daily", "weekly", "monthly"] as const).map((p) => (
                <option key={p} value={p}>
                  {t(`tasks.period.${p}`)}
                </option>
              ))}
            </NativeSelect>
          </Field>
          <Field id={`${id}-fo`} label={t("tasks.form.reportFormat")}>
            <NativeSelect
              id={`${id}-fo`}
              value={f.report.format}
              onChange={(e) => cambiar({ report: { ...f.report, format: e.target.value as Form["report"]["format"] } })}
            >
              {(["pdf", "xlsx", "csv"] as const).map((p) => (
                <option key={p} value={p}>
                  {t(`tasks.format.${p}`)}
                </option>
              ))}
            </NativeSelect>
          </Field>
        </div>
      ) : null}
      <div className="flex items-center justify-between gap-3">
        <span className="text-sm font-medium text-fg">{t("tasks.form.enabled")}</span>
        <Switch checked={f.enabled} onChange={(v) => cambiar({ enabled: v })} label={t("tasks.form.enabled")} />
      </div>
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={busy}>
          {t("tasks.form.save")}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t("tasks.form.cancel")}
        </Button>
      </div>
    </form>
  );
}
