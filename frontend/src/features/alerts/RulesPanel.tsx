// Pestaña «Reglas» de `/ops/alerts` (FE-43, FE-100, RF-12): lista de las reglas del espacio con su condición en palabras y el
// editor al lado (o a pantalla completa en móvil) para crear o cambiar una. Operador y administrador pueden editar (contrato
// `x-roles`); el núcleo lo hace cumplir. Base: vista de reglas del MVP (lista de tarjetas y hoja de edición), adaptada.
import { Plus, SlidersHorizontal, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useVariables } from "../../routes/panel/hooks/usePanelData";
import { Notice } from "../bookings/parts";
import type { AlertRule } from "./api";
import { useAlertRules, useVariableInfo } from "./hooks";
import { LOCAL_ALARM, localAlarmOf, type Message } from "./model";
import { text, SeverityBadge, SEVERITY_EDGE } from "./parts";
import { RuleEditor } from "./RuleEditor";
import { RuleLine } from "./ruleParts";
import { ruleCause, toBody, draftFromRule } from "./rules";

type Editando = { rule: AlertRule | null } | null;

export function RulesPanel({ spaceId, wide }: { spaceId: string; wide: boolean }) {
  const reglas = useAlertRules(spaceId);
  const vars = useVariables(spaceId);
  const variable = useVariableInfo(spaceId);
  const [editando, setEditando] = useState<Editando>(null);
  const [aviso, setAviso] = useState<Message | null>(null);
  const codigos = (vars.data ?? []).filter((v) => v.enabled !== false).map((v) => v.code);
  const soloEditor = Boolean(editando) && !wide;

  const abrir = (rule: AlertRule | null) => {
    setAviso(null);
    setEditando({ rule });
  };

  const lista =
    reglas.status === "pending" ? (
      <div
        aria-hidden="true"
        className="flex flex-col gap-1.5 rounded-card border border-border bg-surface p-(--pad-card)"
      >
        <Skeleton className="h-9" />
        <Skeleton className="h-9" />
        <Skeleton className="h-9" />
      </div>
    ) : reglas.status === "error" ? (
      <EmptyState
        icon={TriangleAlert}
        title={t("alerts.rules.error.title")}
        hint={t("alerts.error.hint")}
        action={<Button onClick={() => void reglas.refetch()}>{t("state.retry")}</Button>}
      />
    ) : reglas.data.length === 0 ? (
      <EmptyState
        icon={SlidersHorizontal}
        title={t("alerts.rules.empty.title")}
        hint={t("alerts.rules.empty.hint")}
        action={
          <Button onClick={() => abrir(null)}>
            <Plus size={16} aria-hidden="true" />
            {t("alerts.rules.new")}
          </Button>
        }
      />
    ) : (
      <Lista reglas={reglas.data} variable={variable} elegida={editando?.rule?.alert_rule_id} onOpen={abrir} />
    );

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-(--gap)">
      {soloEditor ? null : (
        <div className="flex flex-wrap items-center justify-end gap-2">
          <Button onClick={() => abrir(null)} disabled={editando?.rule === null}>
            <Plus size={16} aria-hidden="true" />
            {t("alerts.rules.new")}
          </Button>
        </div>
      )}
      {aviso && !editando ? <Notice kind="ok" message={aviso} /> : null}
      <div
        className={
          editando && wide
            ? "grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)_minmax(0,1fr)] grid-rows-[minmax(0,1fr)] gap-(--gap)"
            : "min-h-0 flex-1"
        }
      >
        {soloEditor ? null : <div className="relative h-full min-h-0 overflow-y-auto">{lista}</div>}
        {editando ? (
          <div className="relative h-full min-h-0 overflow-y-auto">
            <RuleEditor
              key={editando.rule?.alert_rule_id ?? "new"}
              spaceId={spaceId}
              rule={editando.rule}
              variables={codigos}
              variable={variable}
              onDone={(m) => {
                setEditando(null);
                setAviso(m);
              }}
              onCancel={() => setEditando(null)}
            />
          </div>
        ) : null}
      </div>
    </div>
  );
}

function Lista({
  reglas,
  variable,
  elegida,
  onOpen,
}: {
  reglas: AlertRule[];
  variable: ReturnType<typeof useVariableInfo>;
  elegida: string | undefined;
  onOpen: (r: AlertRule) => void;
}) {
  const activas = reglas.filter((r) => r.enabled).length;
  return (
    <div className="flex min-h-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card)">
      <p className="num text-xs text-fg-2" aria-live="polite">
        {t("alerts.rules.countLine", {
          count:
            reglas.length === 1 ? t("alerts.rules.count.one") : t("alerts.rules.count.other", { n: reglas.length }),
          active: activas === 1 ? t("alerts.rules.active.one") : t("alerts.rules.active.other", { n: activas }),
        })}
      </p>
      <ul aria-label={t("alerts.rules.list.label")} className="flex flex-col gap-0.5">
        {reglas.map((r) => {
          const body = toBody(draftFromRule(r));
          const causa = ruleCause(body, variable(r.variable), "title");
          const titulo = causa ? text(causa) : t("alerts.cause.unknown");
          const alarma = localAlarmOf(r);
          const minutos = Math.round((r.hold_seconds / 60) * 100) / 100;
          const actual = r.alert_rule_id === elegida;
          return (
            <li key={r.alert_rule_id}>
              <button
                type="button"
                aria-current={actual ? "true" : undefined}
                aria-label={t("alerts.rules.editRule", { cause: titulo })}
                onClick={() => onOpen(r)}
                className={cn(
                  "block w-full rounded-control border-l-4 text-left transition-colors duration-(--dur-fast) ease-spazia hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none",
                  SEVERITY_EDGE[r.severity],
                  actual && "bg-accent-soft hover:bg-accent-soft",
                )}
              >
                <RuleLine
                  cause={titulo}
                  severity={<SeverityBadge severity={r.severity} />}
                  hold={minutos > 0 ? t("alerts.rules.hold", { n: minutos }) : t("alerts.rules.holdNone")}
                  escalation={t("alerts.rules.escalation", { n: r.escalation_minutes ?? 30 })}
                  localAlarm={alarma === "none" ? null : t(LOCAL_ALARM[alarma])}
                  enabled={r.enabled}
                />
              </button>
            </li>
          );
        })}
      </ul>
    </div>
  );
}
