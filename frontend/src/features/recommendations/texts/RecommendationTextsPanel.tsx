// Editor de los textos de los consejos del espacio (FE-109, RF-11): cada consejo con su nombre de regla, contador,
// validación de variables en línea y vista previa resaltada; guarda solo lo cambiado y se aplica sin desplegar.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Lightbulb, TriangleAlert } from "lucide-react";
import { useId, useMemo, useState } from "react";
import { catalogClass } from "../../../api/queries";
import { Button } from "../../../components/ui/Button";
import { EmptyState } from "../../../components/ui/EmptyState";
import { Skeleton } from "../../../components/ui/Skeleton";
import { registerMessages, t } from "../../../i18n";
import { cn } from "../../../lib/cn";
import { ruleOf } from "../model";
import { recommendationsMessages } from "../messages";
import { listTexts, saveTexts, type RecommendationText } from "./api";
import { recommendationTextsMessages } from "./messages";
import { MAX_LENGTH, changed, segments, validateText } from "./model";

registerMessages(recommendationsMessages);
registerMessages(recommendationTextsMessages);

const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeStyle: "short" });
const FIELD =
  "min-h-16 w-full min-w-0 resize-y rounded-control border border-border-strong bg-surface px-2 py-1.5 text-sm text-fg transition-colors duration-(--dur-fast) ease-spazia outline-none hover:bg-hover focus-visible:border-accent focus-visible:ring-2 focus-visible:ring-(--ring) aria-invalid:border-critical";

export function RecommendationTextsPanel({ spaceId }: { spaceId: string }) {
  const qc = useQueryClient();
  const clave = ["recommendation-texts", spaceId] as const;
  const q = useQuery({ queryKey: clave, queryFn: ({ signal }) => listTexts(spaceId, { signal }), ...catalogClass });
  const guardar = useMutation({
    mutationFn: (items: { recommendation_code: string; text: string }[]) => saveTexts(spaceId, items),
    onSuccess: (items) => {
      qc.setQueryData(clave, items);
      void qc.invalidateQueries({ queryKey: ["recommendations"] });
    },
  });
  const [borrador, setBorrador] = useState<Record<string, string>>({});
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const guardados = useMemo(
    () => Object.fromEntries((q.data ?? []).map((r) => [r.recommendation_code, r.text])),
    [q.data],
  );
  const pendientes = changed(guardados, borrador);
  const errores = Object.fromEntries(pendientes.map((p) => [p.recommendation_code, validateText(p.text)]));
  const hayError = Object.values(errores).some(Boolean);

  if (q.status === "pending") return <Skeleton className="h-48" />;
  if (q.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("recsTexts.error")}
        action={<Button onClick={() => void q.refetch()}>{t("state.retry")}</Button>}
      />
    );
  if (q.data.length === 0)
    return <EmptyState icon={Lightbulb} title={t("recsTexts.empty.title")} hint={t("recsTexts.empty.hint")} />;

  const enviar = () =>
    guardar.mutate(pendientes, {
      onSuccess: () => {
        setBorrador({});
        setAviso({ text: t("recsTexts.saved") });
      },
      onError: () => setAviso({ text: t("recsTexts.err.save"), error: true }),
    });
  const variables = `{iuv} (${t("recsTexts.var.iuv")}), {temperatura} (${t("recsTexts.var.temperatura")})`;
  return (
    <section
      aria-labelledby="rt-t"
      className="grid min-w-0 gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex flex-wrap items-start gap-2">
        <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Lightbulb size={14} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id="rt-t" className="text-base font-semibold text-fg">
            {t("recsTexts.title")}
          </h2>
          <p className="text-xs text-fg-3">{t("recsTexts.hint")}</p>
          <p className="text-xs text-fg-2">{t("recsTexts.vars", { vars: variables })}</p>
        </div>
        {pendientes.length ? (
          <span className="text-xs text-fg-2" aria-live="polite">
            {t("recsTexts.pending", { n: pendientes.length })}
          </span>
        ) : null}
        <Button variant="ghost" onClick={() => setBorrador({})} disabled={!pendientes.length || guardar.isPending}>
          {t("recsTexts.discard")}
        </Button>
        <Button onClick={enviar} disabled={!pendientes.length || hayError || guardar.isPending}>
          {t("recsTexts.save")}
        </Button>
      </div>
      <p
        role={aviso?.error ? "alert" : "status"}
        className={cn("min-h-4 text-xs", aviso?.error ? "text-critical-fg" : "text-ok-fg")}
      >
        {aviso?.text ?? ""}
      </p>
      <ul className="grid gap-3 lg:grid-cols-2">
        {q.data.map((r) => (
          <TextItem
            key={r.recommendation_code}
            r={r}
            value={borrador[r.recommendation_code] ?? r.text}
            error={errores[r.recommendation_code] ?? null}
            onChange={(v) => setBorrador((b) => ({ ...b, [r.recommendation_code]: v }))}
          />
        ))}
      </ul>
    </section>
  );
}

function TextItem({
  r,
  value,
  error,
  onChange,
}: {
  r: RecommendationText;
  value: string;
  error: ReturnType<typeof validateText>;
  onChange: (v: string) => void;
}) {
  const id = useId();
  const regla = ruleOf(r.recommendation_code);
  return (
    <li className="grid gap-1 rounded-control border border-border p-2">
      <div className="flex items-center justify-between gap-2">
        <label htmlFor={id} className="text-sm font-medium text-fg">
          {t(regla.key)}
        </label>
        <span className={cn("num text-xs", value.length > MAX_LENGTH ? "text-critical-fg" : "text-fg-3")}>
          {t("recsTexts.count", { n: value.length, max: MAX_LENGTH })}
        </span>
      </div>
      <textarea
        id={id}
        value={value}
        rows={2}
        onChange={(e) => onChange(e.target.value)}
        aria-invalid={Boolean(error)}
        aria-describedby={`${id}-p${error ? ` ${id}-e` : ""}`}
        className={FIELD}
      />
      {error ? (
        <p id={`${id}-e`} className="text-xs text-critical-fg">
          {t(error.key, error.params)}
        </p>
      ) : null}
      <p id={`${id}-p`} className="text-xs text-fg-2">
        <span className="me-1 font-medium">{t("recsTexts.preview")}</span>
        {segments(value).map((s, i) =>
          s.variable ? (
            <mark key={i} className="rounded-chip bg-accent-soft px-1 text-fg">
              {s.text}
            </mark>
          ) : (
            <span key={i}>{s.text}</span>
          ),
        )}
      </p>
      <p className="num text-xs text-fg-3">{t("recsTexts.updated", { date: FECHA.format(new Date(r.updated_at)) })}</p>
    </li>
  );
}
