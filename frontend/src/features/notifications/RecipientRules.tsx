// Reglas de destinatarios del espacio (FE-108, RF-13, DLT-015): tabla densa con etapa, severidad, destinatario, canal,
// silencio y activación, edición en panel lateral y el plazo de escalamiento que fijan las reglas de alerta.
import { Pencil, Plus, TriangleAlert, Users } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { useAlertRules } from "../alerts/hooks";
import type { RecipientRule } from "./api";
import { usePeople, useRecipientRules, useSaveRule } from "./hooks";
import { CHANNEL, DEFAULT_ESCALATION_MIN, SEVERITY, STAGE, TARGET, newRule, quietOf, sortRules } from "./model";
import { Switch, Toast } from "./parts";
import { RuleForm } from "./RuleForm";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";

export function RecipientRules({ spaceId, isAdmin }: { spaceId: string; isAdmin: boolean }) {
  const reglas = useRecipientRules(spaceId);
  const alertas = useAlertRules(spaceId);
  const personas = usePeople(isAdmin);
  const guardar = useSaveRule(spaceId);
  const [editando, setEditando] = useState<RecipientRule | null>(null);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const nombre = (id: string | null | undefined) => personas.data?.find((p) => p.user_id === id)?.display_name;
  const plazos = [...new Set((alertas.data ?? []).map((a) => a.escalation_minutes ?? DEFAULT_ESCALATION_MIN))];
  const desde = plazos.length ? Math.min(...plazos) : DEFAULT_ESCALATION_MIN;
  const hasta = plazos.length ? Math.max(...plazos) : DEFAULT_ESCALATION_MIN;

  const salvar = (r: RecipientRule) =>
    guardar.mutate(r, {
      onSuccess: () => {
        setEditando(null);
        setAviso({ text: t("notif.rules.form.saved") });
      },
      onError: () => setAviso({ text: t("notif.error.action"), error: true }),
    });

  if (reglas.status === "pending")
    return (
      <div aria-hidden="true" className="grid gap-1">
        {[0, 1, 2, 3].map((i) => (
          <Skeleton key={i} className="h-8" />
        ))}
      </div>
    );
  if (reglas.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("notif.rules.error")}
        hint={t("notif.error.hint")}
        action={<Button onClick={() => void reglas.refetch()}>{t("state.retry")}</Button>}
      />
    );
  const lista = sortRules(reglas.data);
  return (
    <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(320px,400px)]">
      <section
        aria-labelledby="nr-t"
        className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
      >
        <div className="flex flex-wrap items-start gap-2">
          <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
            <Users size={14} aria-hidden="true" />
          </span>
          <div className="min-w-0 flex-1">
            <h2 id="nr-t" className="text-base font-semibold text-fg">
              {t("notif.rules.title")}
            </h2>
            <p className="text-xs text-fg-3">{t("notif.rules.hint")}</p>
            <p className="num text-xs text-fg-2">
              {desde === hasta
                ? t("notif.rules.escalation", { min: desde })
                : t("notif.rules.escalationRange", { from: desde, to: hasta })}
            </p>
          </div>
          <Button variant="outline" onClick={() => setEditando(newRule("escalation"))}>
            <Plus size={14} aria-hidden="true" />
            {t("notif.rules.addEscalation")}
          </Button>
          <Button onClick={() => setEditando(newRule())}>
            <Plus size={14} aria-hidden="true" />
            {t("notif.rules.add")}
          </Button>
        </div>
        <Toast text={aviso?.text ?? null} error={aviso?.error} />
        {lista.length === 0 ? (
          <EmptyState icon={Users} title={t("notif.rules.empty.title")} hint={t("notif.rules.empty.hint")} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full border-collapse">
              <caption className="sr-only">{t("notif.rules.table")}</caption>
              <thead className="border-b border-border bg-sunken">
                <tr>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.stage")}
                  </th>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.severity")}
                  </th>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.target")}
                  </th>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.channel")}
                  </th>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.quiet")}
                  </th>
                  <th scope="col" className={TH}>
                    {t("notif.rules.col.enabled")}
                  </th>
                  <th scope="col" className={TH}>
                    <span className="sr-only">{t("notif.rules.col.actions")}</span>
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {lista.map((r, i) => {
                  const q = quietOf(r);
                  return (
                    <tr
                      key={r.recipient_rule_id ?? i}
                      className="h-8 transition-colors duration-(--dur-fast) hover:bg-hover"
                    >
                      <td className={TD}>
                        <Badge tone={r.stage === "escalation" ? "warn" : "accent"}>{t(STAGE[r.stage])}</Badge>
                      </td>
                      <td className={TD}>
                        <Badge tone={SEVERITY[r.min_severity].tone}>{t(SEVERITY[r.min_severity].key)}</Badge>
                      </td>
                      <td className={TD}>
                        {r.target_user_id
                          ? (nombre(r.target_user_id) ?? t("notif.rules.person"))
                          : t(TARGET[r.target_role])}
                      </td>
                      <td className={TD}>{t(CHANNEL[r.channel])}</td>
                      <td className={`${TD} text-fg-2`}>{t(q.key, q.params)}</td>
                      <td className={TD}>
                        <Switch
                          checked={r.enabled}
                          onChange={(v) => salvar({ ...r, enabled: v })}
                          label={t("notif.rules.toggleLabel", { n: i + 1 })}
                          disabled={guardar.isPending}
                        />
                      </td>
                      <td className={TD}>
                        <Button
                          variant="ghost"
                          size="icon"
                          onClick={() => setEditando(r)}
                          aria-label={t("notif.rules.editLabel", { n: i + 1 })}
                        >
                          <Pencil size={14} aria-hidden="true" />
                        </Button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </section>
      {editando ? (
        <RuleForm
          key={editando.recipient_rule_id ?? editando.stage}
          initial={editando}
          people={isAdmin ? (personas.data ?? []) : null}
          busy={guardar.isPending}
          onSave={salvar}
          onCancel={() => setEditando(null)}
        />
      ) : null}
    </div>
  );
}
