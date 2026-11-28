// Métricas de evaluación local de una versión (FE-64, SPEC-023 §2.1 D): lectura con barras y edición con validación en línea.
// Una versión aprobada ya no admite cambios (409), así que la edición solo se ofrece a las candidatas.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Gauge, Pencil, Plus } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Campo } from "../audit/parts";
import { Module, Toast } from "../notifications/parts";
import { setMetrics, type ModelMetrics, type ModelVersion } from "./api";
import { CAMPO } from "./fields";
import { errorText, formatDay, formatNumber, formatRatio } from "./format";
import { mkeys } from "./hooks";

const RATIOS = ["precision", "recall", "coverage"] as const;
type Draft = Record<"precision" | "recall" | "mae" | "coverage" | "dataset" | "date" | "notes", string>;

const draftOf = (m: ModelMetrics | null | undefined): Draft => ({
  precision: m ? String(m.precision) : "",
  recall: m ? String(m.recall) : "",
  mae: m ? String(m.mae) : "",
  coverage: m ? String(m.interval_coverage) : "",
  dataset: m?.dataset_label ?? "",
  date: m?.evaluated_at ?? "",
  notes: m?.notes ?? "",
});

const toNumber = (s: string) => (s.trim() === "" ? Number.NaN : Number(s.replace(",", ".")));

function validate(d: Draft): Partial<Record<keyof Draft, Key>> {
  const errores: Partial<Record<keyof Draft, Key>> = {};
  for (const campo of RATIOS) {
    const n = toNumber(d[campo]);
    if (!(n >= 0 && n <= 1)) errores[campo] = "models.metrics.ratioError";
  }
  if (!(toNumber(d.mae) >= 0)) errores.mae = "models.metrics.maeError";
  if (!d.dataset.trim()) errores.dataset = "models.metrics.required";
  if (!d.date) errores.date = "models.metrics.required";
  return errores;
}

const LABEL = {
  precision: "models.metrics.precision",
  recall: "models.metrics.recall",
  mae: "models.metrics.mae",
  coverage: "models.metrics.coverage",
  dataset: "models.metrics.dataset",
  date: "models.metrics.date",
  notes: "models.metrics.notes",
} as const;

function Reading({ metrics }: { metrics: ModelMetrics }) {
  const proporciones = [
    [LABEL.precision, metrics.precision],
    [LABEL.recall, metrics.recall],
    [LABEL.coverage, metrics.interval_coverage],
  ] as const;
  return (
    <div className="grid gap-2">
      <dl className="grid gap-1.5">
        {proporciones.map(([clave, valor]) => (
          <div key={clave} className="grid grid-cols-[minmax(0,11rem)_1fr_3.5rem] items-center gap-2 text-sm">
            <dt className="truncate text-fg-2">{t(clave)}</dt>
            <dd aria-hidden="true" className="h-1.5 overflow-hidden rounded-full bg-sunken">
              <span
                className="block h-full origin-left bg-accent transition-transform duration-(--dur-slow) ease-spazia starting:scale-x-0"
                style={{ transform: `scaleX(${valor})` }}
              />
            </dd>
            <dd className="num text-right font-semibold text-fg">{formatRatio(valor)}</dd>
          </div>
        ))}
        <div className="flex justify-between gap-2 text-sm">
          <dt className="text-fg-2">{t(LABEL.mae)}</dt>
          <dd className="num font-semibold text-fg">{formatNumber(metrics.mae)}</dd>
        </div>
      </dl>
      <p className="text-xs text-fg-3">
        {t("models.metrics.evaluated", { dataset: metrics.dataset_label, date: formatDay(metrics.evaluated_at) })}
      </p>
      {metrics.notes ? <p className="text-xs break-words text-fg-2">{metrics.notes}</p> : null}
    </div>
  );
}

function MetricsForm({
  version,
  onDone,
}: {
  version: ModelVersion;
  onDone: (aviso: { text: string; error?: boolean } | null) => void;
}) {
  const cliente = useQueryClient();
  const [draft, setDraft] = useState(() => draftOf(version.metrics));
  const [intentado, setIntentado] = useState(false);
  const errores = validate(draft);
  const guardar = useMutation({
    mutationFn: () =>
      setMetrics(version.model_version_id ?? "", {
        precision: toNumber(draft.precision),
        recall: toNumber(draft.recall),
        mae: toNumber(draft.mae),
        interval_coverage: toNumber(draft.coverage),
        dataset_label: draft.dataset.trim(),
        evaluated_at: draft.date,
        ...(draft.notes.trim() ? { notes: draft.notes.trim() } : {}),
      }),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: mkeys.versions });
      onDone({ text: t("models.metrics.saved") });
    },
    onError: (e) => onDone({ text: errorText(e, "models.err.approved"), error: true }),
  });

  const campo = (nombre: keyof Draft, extra: { type?: string; hint?: Key; max?: number }) => {
    const id = `metric-${nombre}`;
    const error = intentado ? errores[nombre] : undefined;
    return (
      <Campo
        key={nombre}
        id={id}
        label={t(LABEL[nombre])}
        error={error ? t(error) : undefined}
        hint={extra.hint ? t(extra.hint) : undefined}
      >
        <input
          id={id}
          type={extra.type ?? "text"}
          inputMode={extra.type ? undefined : nombre === "dataset" || nombre === "notes" ? "text" : "decimal"}
          maxLength={extra.max}
          value={draft[nombre]}
          onChange={(e) => setDraft((d) => ({ ...d, [nombre]: e.target.value }))}
          aria-invalid={Boolean(error)}
          aria-describedby={error ? `${id}-err` : extra.hint ? `${id}-hint` : undefined}
          className={CAMPO}
        />
      </Campo>
    );
  };

  return (
    <form
      noValidate
      className="grid gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        setIntentado(true);
        if (Object.keys(errores).length === 0) guardar.mutate();
      }}
    >
      <div className="grid gap-2 sm:grid-cols-2">
        {campo("precision", { hint: "models.metrics.ratioHint" })}
        {campo("recall", { hint: "models.metrics.ratioHint" })}
        {campo("mae", { hint: "models.metrics.maeHint" })}
        {campo("coverage", { hint: "models.metrics.ratioHint" })}
        {campo("dataset", { max: 120 })}
        {campo("date", { type: "date" })}
      </div>
      {campo("notes", { max: 500 })}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={guardar.isPending}>
          {t(guardar.isPending ? "models.metrics.saving" : "models.metrics.save")}
        </Button>
        <Button type="button" variant="outline" onClick={() => onDone(null)}>
          {t("models.cancel")}
        </Button>
      </div>
    </form>
  );
}

export function Metrics({ version }: { version: ModelVersion }) {
  const [editando, setEditando] = useState(false);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const editable = version.status === "candidate";
  const Icono = version.metrics ? Pencil : Plus;
  return (
    <Module
      title={t("models.metrics.title")}
      hint={t("models.metrics.hint")}
      icon={Gauge}
      action={
        editable && !editando ? (
          <Button
            variant="outline"
            onClick={() => {
              setAviso(null);
              setEditando(true);
            }}
          >
            <Icono size={14} aria-hidden="true" />
            {t(version.metrics ? "models.metrics.edit" : "models.metrics.add")}
          </Button>
        ) : undefined
      }
    >
      {editando && editable ? (
        <MetricsForm
          version={version}
          onDone={(a) => {
            setEditando(false);
            setAviso(a);
          }}
        />
      ) : version.metrics ? (
        <Reading metrics={version.metrics} />
      ) : (
        <p className="text-sm text-fg-2">{t("models.metrics.none")}</p>
      )}
      {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
    </Module>
  );
}
