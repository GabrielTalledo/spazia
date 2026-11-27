// Formulario del ensayo de restauración (CP-30, RNF-08): registra uno nuevo o cierra el que está en curso, con las mismas
// reglas que el servidor para avisar en línea; el aprobado exige recuperar en 30 min o menos y perder 5 min o menos.
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { ProblemError } from "../../api/http";
import { t, type Key } from "../../i18n";
import { describedBy, Field, FIELD } from "../bookings/parts";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { BackupDrill } from "./api";
import { useSaveDrill } from "./hooks";
import { draftOf, SOURCE, toWrite, validateDrill, type DrillDraft, type DrillErrors } from "./model";

const FUENTES = ["logical_dump", "pitr", "snapshot"] as const;
const RESULTADOS = ["running", "passed", "failed"] as const;
const NOMBRE = { running: "ops.drill.running", passed: "ops.drill.passed", failed: "ops.drill.failed" } as const;

export function DrillForm({ current, onDone }: { current?: BackupDrill; onDone: () => void }) {
  const id = useId();
  const guardar = useSaveDrill();
  const [d, setD] = useState<DrillDraft>(() => draftOf(current));
  const [errores, setErrores] = useState<DrillErrors>({});
  const [fallo, setFallo] = useState<Key | null>(null);
  const cambiar = (c: Partial<DrillDraft>) => setD((x) => ({ ...x, ...c }));
  const cerrado = d.outcome !== "running";
  const err = (campo: keyof DrillDraft) => (errores[campo] ? { key: errores[campo] as Key } : null);

  const enviar = () => {
    const e = validateDrill(d);
    setErrores(e);
    setFallo(null);
    if (Object.keys(e).length > 0) return;
    guardar.mutate(
      { id: current?.backup_drill_id, body: toWrite(d) },
      {
        onSuccess: onDone,
        onError: (x) => setFallo(x instanceof ProblemError && x.status === 409 ? "ops.form.closed" : "ops.form.fail"),
      },
    );
  };

  return (
    <form
      aria-labelledby={`${id}-t`}
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        enviar();
      }}
      className="grid gap-3 rounded-card border border-border-strong bg-surface p-(--pad-card) shadow-card transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0 motion-reduce:transition-none"
    >
      <h3 id={`${id}-t`} className="text-base font-semibold text-fg">
        {t(current ? "ops.form.edit" : "ops.form.new")}
      </h3>
      <div className="grid gap-3 sm:grid-cols-2">
        <Field id={`${id}-so`} label={t("ops.form.source")}>
          <NativeSelect
            id={`${id}-so`}
            value={d.source}
            onChange={(e) => cambiar({ source: e.target.value as DrillDraft["source"] })}
          >
            {FUENTES.map((s) => (
              <option key={s} value={s}>
                {t(SOURCE[s])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id={`${id}-ta`} label={t("ops.form.target")} hint={t("ops.form.targetHint")} error={err("target")}>
          <input
            id={`${id}-ta`}
            className={FIELD}
            maxLength={120}
            value={d.target}
            aria-invalid={Boolean(errores.target)}
            aria-describedby={describedBy(`${id}-ta`, true, Boolean(errores.target))}
            onChange={(e) => cambiar({ target: e.target.value })}
          />
        </Field>
        <Field id={`${id}-st`} label={t("ops.form.started")} error={err("startedAt")}>
          <input
            id={`${id}-st`}
            type="datetime-local"
            className={FIELD}
            value={d.startedAt}
            aria-invalid={Boolean(errores.startedAt)}
            aria-describedby={describedBy(`${id}-st`, false, Boolean(errores.startedAt))}
            onChange={(e) => cambiar({ startedAt: e.target.value })}
          />
        </Field>
        <Field id={`${id}-ou`} label={t("ops.form.outcome")}>
          <NativeSelect
            id={`${id}-ou`}
            value={d.outcome}
            onChange={(e) => cambiar({ outcome: e.target.value as DrillDraft["outcome"] })}
          >
            {RESULTADOS.map((s) => (
              <option key={s} value={s}>
                {t(NOMBRE[s])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        {cerrado ? (
          <>
            <Field id={`${id}-fi`} label={t("ops.form.finished")} error={err("finishedAt")}>
              <input
                id={`${id}-fi`}
                type="datetime-local"
                className={FIELD}
                value={d.finishedAt}
                aria-invalid={Boolean(errores.finishedAt)}
                aria-describedby={describedBy(`${id}-fi`, false, Boolean(errores.finishedAt))}
                onChange={(e) => cambiar({ finishedAt: e.target.value })}
              />
            </Field>
            <Field id={`${id}-rt`} label={t("ops.form.rto")} error={err("rtoMin")}>
              <input
                id={`${id}-rt`}
                inputMode="decimal"
                className={FIELD}
                value={d.rtoMin}
                aria-invalid={Boolean(errores.rtoMin)}
                aria-describedby={describedBy(`${id}-rt`, false, Boolean(errores.rtoMin))}
                onChange={(e) => cambiar({ rtoMin: e.target.value })}
              />
            </Field>
            <Field id={`${id}-rp`} label={t("ops.form.rpo")} error={err("rpoMin")}>
              <input
                id={`${id}-rp`}
                inputMode="decimal"
                className={FIELD}
                value={d.rpoMin}
                aria-invalid={Boolean(errores.rpoMin)}
                aria-describedby={describedBy(`${id}-rp`, false, Boolean(errores.rpoMin))}
                onChange={(e) => cambiar({ rpoMin: e.target.value })}
              />
            </Field>
          </>
        ) : null}
      </div>
      <Field id={`${id}-no`} label={t("ops.form.notes")}>
        <textarea
          id={`${id}-no`}
          rows={2}
          maxLength={2000}
          className="min-w-0 rounded-control border border-border-strong bg-surface px-2 py-1.5 text-base text-fg"
          value={d.notes}
          onChange={(e) => cambiar({ notes: e.target.value })}
        />
      </Field>
      <Toast text={fallo ? t(fallo) : null} error />
      <div className="flex justify-end gap-2">
        <Button type="button" variant="outline" onClick={onDone}>
          {t("ops.form.cancel")}
        </Button>
        <Button type="submit" disabled={guardar.isPending}>
          {t(guardar.isPending ? "ops.form.saving" : "ops.form.save")}
        </Button>
      </div>
    </form>
  );
}
