// Formulario para generar un reporte bajo demanda (FE-73, F-05): periodo (ayer, 7 días, mes anterior o a medida), formato y
// secciones elegibles. Los periodos fijos se calculan solos y se muestran como texto; «A medida» abre las fechas.
import { FileText } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { FIELD } from "../bookings/parts";
import { Module } from "../notifications/parts";
import { formatDay } from "../tasks/format";
import { NativeSelect } from "../spaces/NativeSelect";
import type { ReportCreate, ReportKind } from "./api";
import {
  FORMATS,
  REQUEST_KINDS,
  SECTIONS,
  SECTION_LABEL,
  KIND_LABEL,
  limaToday,
  newForm,
  presetPeriod,
  toRequest,
  validateReport,
  type ReportErrors,
} from "./model";

export function ReportForm({ busy, onSubmit }: { busy: boolean; onSubmit: (body: ReportCreate) => void }) {
  const id = useId();
  const hoy = limaToday();
  const [f, setF] = useState(() => newForm(hoy));
  const [errores, setErrores] = useState<ReportErrors>({});
  const aMedida = f.kind === "custom";

  const elegirTipo = (kind: ReportKind) => {
    const p = presetPeriod(kind, hoy);
    setF((x) => ({ ...x, kind, ...(p ? { start: p.start, end: p.end } : {}) }));
  };
  const alternar = (s: (typeof SECTIONS)[number]) =>
    setF((x) => ({
      ...x,
      sections: x.sections.includes(s)
        ? x.sections.filter((o) => o !== s)
        : SECTIONS.filter((o) => o === s || x.sections.includes(o)),
    }));
  const enviar = () => {
    const e = validateReport(f, hoy);
    setErrores(e);
    if (Object.keys(e).length === 0) onSubmit(toRequest(f));
  };

  return (
    <Module title={t("reports.form.title")} icon={FileText}>
      <form
        noValidate
        aria-label={t("reports.form.title")}
        onSubmit={(e) => {
          e.preventDefault();
          enviar();
        }}
        className="grid gap-3"
      >
        <Field id={`${id}-k`} label={t("reports.form.kind")}>
          <NativeSelect id={`${id}-k`} value={f.kind} onChange={(e) => elegirTipo(e.target.value as ReportKind)}>
            {REQUEST_KINDS.map((k) => (
              <option key={k} value={k}>
                {t(KIND_LABEL[k])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        {aMedida ? (
          <div className="grid grid-cols-2 gap-3">
            <Field id={`${id}-d`} label={t("reports.form.from")} error={errores.start ? t(errores.start) : undefined}>
              <input
                id={`${id}-d`}
                type="date"
                max={hoy}
                className={FIELD}
                aria-invalid={Boolean(errores.start)}
                aria-describedby={errores.start ? `${id}-d-err` : undefined}
                value={f.start}
                onChange={(e) => setF({ ...f, start: e.target.value })}
              />
            </Field>
            <Field id={`${id}-h`} label={t("reports.form.to")} error={errores.end ? t(errores.end) : undefined}>
              <input
                id={`${id}-h`}
                type="date"
                max={hoy}
                className={FIELD}
                aria-invalid={Boolean(errores.end)}
                aria-describedby={errores.end ? `${id}-h-err` : undefined}
                value={f.end}
                onChange={(e) => setF({ ...f, end: e.target.value })}
              />
            </Field>
          </div>
        ) : (
          <p className="num text-sm text-fg-2">
            {t("reports.form.range", { from: formatDay(f.start), to: formatDay(f.end) })}
          </p>
        )}
        <Field id={`${id}-f`} label={t("reports.form.format")}>
          <NativeSelect
            id={`${id}-f`}
            value={f.format}
            onChange={(e) => setF({ ...f, format: e.target.value as (typeof FORMATS)[number] })}
          >
            {FORMATS.map((o) => (
              <option key={o} value={o}>
                {t(`reports.format.${o}`)}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <fieldset className="grid gap-1.5" aria-describedby={errores.sections ? `${id}-s-err` : undefined}>
          <legend className="mb-1 text-sm font-medium text-fg">{t("reports.form.sections")}</legend>
          <div className="grid gap-1.5 sm:grid-cols-2">
            {SECTIONS.map((s) => (
              <label key={s} className="flex min-h-6 items-center gap-2 text-sm text-fg">
                <input
                  type="checkbox"
                  checked={f.sections.includes(s)}
                  onChange={() => alternar(s)}
                  className="size-4 accent-(--accent)"
                />
                {t(SECTION_LABEL[s])}
              </label>
            ))}
          </div>
          {errores.sections ? (
            <p id={`${id}-s-err`} role="alert" className="text-xs text-critical-fg">
              {t(errores.sections)}
            </p>
          ) : null}
        </fieldset>
        <Button type="submit" disabled={busy}>
          {t(busy ? "reports.form.generating" : "reports.form.generate")}
        </Button>
      </form>
    </Module>
  );
}
