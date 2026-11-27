// Metas de los indicadores con semáforo (FE-86): lista con el último valor y su luz, edición en línea de sentido y umbrales
// con validación del orden, vista previa de la luz antes de guardar, alta de metas nuevas y quitar. El servidor responde la
// luz definitiva. Base: TargetsDialog del MVP (validateTarget y formulario por indicador), de diálogo a edición en línea.
import { Plus } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import type { GoalDirection, IndicatorDefinition, IndicatorGoalStatus } from "./api";
import { useDefinitions, useGoalMutations, useGoals } from "./hooks";
import { formatValue, LIGHT_KEY, LIGHT_TONE, previewLight, validateGoal } from "./model";
import { Callout, Empty, FIELD, LoadError, RowsSkeleton } from "./parts";

type Draft = { code: string; direction: GoalDirection; warn: string; alert: string };
const numero = (s: string) => (s.trim() === "" ? NaN : Number(s.replace(",", ".")));

export function GoalsTab({ spaceId }: { spaceId: string }) {
  const metas = useGoals(spaceId);
  const defs = useDefinitions();
  const { guardar, quitar } = useGoalMutations(spaceId);
  const [draft, setDraft] = useState<Draft | null>(null);
  const [aviso, setAviso] = useState<"saved" | "removed" | "error" | null>(null);

  if (metas.status === "pending" || defs.status === "pending") return <RowsSkeleton rows={5} />;
  if (metas.status === "error" || defs.status === "error")
    return <LoadError onRetry={() => void Promise.all([metas.refetch(), defs.refetch()])} />;

  const def = (code: string) => defs.data.find((d) => d.indicator_code === code);
  const libres = defs.data.filter((d) => d.available && !metas.data.some((m) => m.indicator_code === d.indicator_code));
  const editar = (m: IndicatorGoalStatus) => {
    setAviso(null);
    setDraft({
      code: m.indicator_code,
      direction: m.direction,
      warn: String(m.warn_value),
      alert: String(m.alert_value),
    });
  };
  const nueva = () => {
    setAviso(null);
    if (libres[0]) setDraft({ code: libres[0].indicator_code, direction: "higher_is_better", warn: "", alert: "" });
  };
  const enviar = () => {
    if (!draft) return;
    const goal = { direction: draft.direction, warn_value: numero(draft.warn), alert_value: numero(draft.alert) };
    if (validateGoal(goal)) return;
    guardar.mutate(
      { code: draft.code, goal },
      { onSuccess: () => (setDraft(null), setAviso("saved")), onError: () => setAviso("error") },
    );
  };
  const borrar = (code: string) =>
    quitar.mutate(code, { onSuccess: () => (setDraft(null), setAviso("removed")), onError: () => setAviso("error") });
  const esNueva = draft !== null && !metas.data.some((m) => m.indicator_code === draft.code);

  return (
    <Module
      title={t("stats.goal.title")}
      actions={
        libres.length > 0 && !esNueva ? (
          <Button variant="outline" onClick={nueva}>
            <Plus size={14} aria-hidden="true" />
            {t("stats.goal.add")}
          </Button>
        ) : undefined
      }
    >
      <p className="text-sm text-fg-2">{t("stats.goal.hint")}</p>
      {aviso ? <Callout kind={aviso === "error" ? "error" : "ok"}>{t(`stats.goal.${aviso}`)}</Callout> : null}
      {esNueva && draft ? (
        <Editor
          draft={draft}
          setDraft={setDraft}
          opciones={libres}
          valor={null}
          unidad={def(draft.code)?.unit ?? null}
          onSave={enviar}
          pending={guardar.isPending}
        />
      ) : null}
      {metas.data.length === 0 && !esNueva ? (
        <Empty title={t("stats.goal.empty")} hint={t("stats.goal.emptyHint")} />
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {metas.data.map((m) => {
            const d = def(m.indicator_code);
            const nombre = d?.name ?? t("stats.goal.indicator");
            const editando = draft?.code === m.indicator_code;
            return (
              <li key={m.indicator_code} className="flex flex-col gap-2 py-2">
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                  <Badge tone={LIGHT_TONE[m.light]}>{t(LIGHT_KEY[m.light])}</Badge>
                  <span className="min-w-0 flex-1 font-medium text-fg">{nombre}</span>
                  <span className="num text-sm text-fg-2">
                    {t("stats.goal.valueLine", { value: formatValue(m.value, d?.unit ?? null) ?? t("stats.noData") })}
                  </span>
                  <span className="num text-xs text-fg-3">
                    {t("stats.goal.rule", {
                      direction: t(m.direction === "higher_is_better" ? "stats.goal.higher" : "stats.goal.lower"),
                      warn: formatValue(m.warn_value, null) ?? "",
                      alert: formatValue(m.alert_value, null) ?? "",
                    })}
                  </span>
                  {!editando ? (
                    <div className="flex gap-1">
                      <Button
                        variant="ghost"
                        onClick={() => editar(m)}
                        aria-label={`${t("stats.goal.edit")} · ${nombre}`}
                      >
                        {t("stats.goal.edit")}
                      </Button>
                      <Button
                        variant="ghost"
                        disabled={quitar.isPending}
                        onClick={() => borrar(m.indicator_code)}
                        aria-label={`${t("stats.goal.remove")} · ${nombre}`}
                      >
                        {t("stats.goal.remove")}
                      </Button>
                    </div>
                  ) : null}
                </div>
                {editando && draft ? (
                  <Editor
                    draft={draft}
                    setDraft={setDraft}
                    valor={m.value}
                    unidad={d?.unit ?? null}
                    onSave={enviar}
                    pending={guardar.isPending}
                  />
                ) : null}
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}

interface EditorProps {
  draft: Draft;
  setDraft: (d: Draft | null) => void;
  opciones?: IndicatorDefinition[];
  valor: number | null;
  unidad: string | null;
  onSave: () => void;
  pending: boolean;
}

function Editor({ draft, setDraft, opciones, valor, unidad, onSave, pending }: EditorProps) {
  const goal = { direction: draft.direction, warn_value: numero(draft.warn), alert_value: numero(draft.alert) };
  const tocado = draft.warn !== "" && draft.alert !== "";
  const error = tocado ? validateGoal(goal) : null;
  const luz = tocado && !error ? previewLight(valor, goal) : null;
  const pon = (c: Partial<Draft>) => setDraft({ ...draft, ...c });
  const idErr = `goal-err-${draft.code}`;
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        onSave();
      }}
      className="motion-fade flex flex-wrap items-end gap-2 rounded-inner border border-border bg-sunken p-2"
    >
      {opciones ? (
        <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
          {t("stats.goal.indicator")}
          <select value={draft.code} onChange={(e) => pon({ code: e.target.value })} className={FIELD}>
            {opciones.map((o) => (
              <option key={o.indicator_code} value={o.indicator_code}>
                {o.name}
              </option>
            ))}
          </select>
        </label>
      ) : null}
      <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
        {t("stats.goal.direction")}
        <select
          value={draft.direction}
          onChange={(e) => pon({ direction: e.target.value as GoalDirection })}
          className={FIELD}
        >
          <option value="higher_is_better">{t("stats.goal.higher")}</option>
          <option value="lower_is_better">{t("stats.goal.lower")}</option>
        </select>
      </label>
      {(["warn", "alert"] as const).map((k) => (
        <label key={k} className="flex flex-col gap-1 text-xs font-medium text-fg-2">
          {t(k === "warn" ? "stats.goal.warn" : "stats.goal.alert")}
          {unidad ? <span className="sr-only">{t("stats.goal.unit", { unit: unidad })}</span> : null}
          <input
            inputMode="decimal"
            value={draft[k]}
            onChange={(e) => pon({ [k]: e.target.value })}
            aria-invalid={Boolean(error) || undefined}
            aria-describedby={error ? idErr : undefined}
            className={cn(FIELD, "num w-28")}
          />
        </label>
      ))}
      {luz ? <Badge tone={LIGHT_TONE[luz]}>{t(LIGHT_KEY[luz])}</Badge> : null}
      <div className="flex gap-1">
        <Button type="submit" disabled={pending || !tocado || Boolean(error)}>
          {t("stats.goal.save")}
        </Button>
        <Button type="button" variant="ghost" onClick={() => setDraft(null)}>
          {t("stats.goal.cancel")}
        </Button>
      </div>
      {error ? (
        <p id={idErr} role="alert" className="w-full text-xs text-critical-fg">
          {t(error)}
        </p>
      ) : null}
    </form>
  );
}
