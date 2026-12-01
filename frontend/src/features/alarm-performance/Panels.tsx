// Secciones del tablero: cifras principales, serie diaria, reglas más frecuentes y listas de lo anómalo. Tablero sobrio
// (ISA-101.01, ISO 9241-112, Few): tonos neutros y color solo para lo que se sale de la referencia, siempre con texto.
import type { ReactNode } from "react";
import { KpiCard } from "../../components/ui/KpiCard";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatDateTime, formatDayMonth } from "../../lib/datetime";
import { formatNumber } from "../../routes/panel/lib/format";
import { Module } from "../../routes/panel/Module";
import type { AlarmPerformance, AlarmRuleRef } from "./api";
import { durationText, REFERENCE_PER_DAY, REFERENCE_PER_HOUR } from "./model";

type Describe = (rule: AlarmRuleRef) => string;

const Flag = ({ text }: { text: string }) => (
  <span className="rounded-full bg-warn-bg px-1.5 py-0.5 text-xs font-medium text-warn-fg">{text}</span>
);

const Note = ({ children }: { children: ReactNode }) => <p className="text-xs text-fg-2">{children}</p>;

const duration = (seconds: number | null) => {
  const d = durationText(seconds);
  return d ? t(d.key, d.params) : null;
};

export function Figures({ data }: { data: AlarmPerformance }) {
  const review = (n: number) => (n > 0 ? <Flag text={t("alarmPerf.review")} /> : undefined);
  return (
    <section aria-label={t("alarmPerf.figures")} className="grid gap-(--gap) sm:grid-cols-2 lg:grid-cols-3">
      <KpiCard
        title={t("alarmPerf.rate")}
        value={formatNumber(data.alarms_per_hour, 2)}
        badge={data.alarms_per_hour > REFERENCE_PER_HOUR ? <Flag text={t("alarmPerf.rate.above")} /> : undefined}
        age={<span className="text-xs text-fg-2">{t("alarmPerf.rate.total", { n: data.total })}</span>}
        footer={<Note>{t("alarmPerf.rate.reference")}</Note>}
      />
      <KpiCard
        title={t("alarmPerf.ack")}
        value={duration(data.mean_seconds_to_ack)}
        footer={<Note>{t("alarmPerf.ack.sample", { n: data.acknowledged_count })}</Note>}
      />
      <KpiCard
        title={t("alarmPerf.close")}
        value={duration(data.mean_seconds_to_close)}
        footer={<Note>{t("alarmPerf.close.sample", { n: data.closed_count })}</Note>}
      />
      <KpiCard
        title={t("alarmPerf.chattering")}
        value={data.chattering_count}
        badge={review(data.chattering_count)}
        footer={<Note>{t("alarmPerf.chattering.rule")}</Note>}
      />
      <KpiCard
        title={t("alarmPerf.standing")}
        value={data.standing_count}
        badge={review(data.standing_count)}
        footer={<Note>{t("alarmPerf.standing.rule", { n: data.standing_threshold_hours })}</Note>}
      />
    </section>
  );
}

export function DailySeries({ daily }: { daily: AlarmPerformance["daily"] }) {
  const max = Math.max(1, ...daily.map((d) => d.count));
  // El mediodía evita que la fecha civil cambie de día al aplicar la zona horaria.
  const label = (date: string) => formatDayMonth(`${date}T12:00:00Z`);
  return (
    <Module title={t("alarmPerf.daily")} actions={<Note>{t("alarmPerf.daily.max", { n: max })}</Note>}>
      <ol aria-label={t("alarmPerf.daily")} className="flex h-36 items-end gap-px border-b border-border">
        {daily.map((d) => {
          const text = t("alarmPerf.daily.bar", { date: label(d.date), n: d.count });
          return (
            <li key={d.date} title={text} className="flex h-full min-w-0 flex-1 items-end">
              <span
                aria-hidden="true"
                className={cn("w-full rounded-t-sm", d.count > REFERENCE_PER_DAY ? "bg-warn-fg" : "bg-fg-3")}
                style={{ height: `${(d.count / max) * 100}%` }}
              />
              <span className="sr-only">{text}</span>
            </li>
          );
        })}
      </ol>
      <div aria-hidden="true" className="num flex justify-between text-xs text-fg-2">
        <span>{daily.length ? label(daily[0].date) : null}</span>
        <span>{daily.length > 1 ? label(daily[daily.length - 1].date) : null}</span>
      </div>
      <Note>{t("alarmPerf.daily.reference", { n: REFERENCE_PER_DAY })}</Note>
    </Module>
  );
}

export function TopRules({ data, describe }: { data: AlarmPerformance; describe: Describe }) {
  return (
    <Module title={t("alarmPerf.top")}>
      {data.top_rules.length === 0 ? (
        <Note>{t("alarmPerf.top.none")}</Note>
      ) : (
        <Table containerProps={{ tabIndex: 0, role: "region", "aria-label": t("alarmPerf.top") }}>
          <TableHeader>
            <TableRow>
              <TableHead>{t("alarmPerf.top.rule")}</TableHead>
              <TableHead>{t("alarmPerf.top.severity")}</TableHead>
              <TableHead className="text-right">{t("alarmPerf.top.count")}</TableHead>
              <TableHead className="text-right">{t("alarmPerf.top.share")}</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.top_rules.map(({ rule, count }, i) => (
              <TableRow key={rule.alert_rule_id ?? i}>
                <TableCell className="whitespace-normal">{describe(rule)}</TableCell>
                <TableCell>{t(`alerts.severity.${rule.severity}`)}</TableCell>
                <TableCell className="text-right">{count}</TableCell>
                <TableCell className="text-right">
                  {t("alarmPerf.percent", { n: formatNumber((count / data.total) * 100, 0) })}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </Module>
  );
}

function RuleList({
  title,
  empty,
  total,
  items,
}: {
  title: string;
  empty: string;
  total: number;
  items: { id: string; rule: string; detail: string }[];
}) {
  return (
    <Module title={title}>
      {items.length === 0 ? (
        <Note>{empty}</Note>
      ) : (
        <ul className="divide-y divide-border">
          {items.map((item) => (
            <li key={item.id} className="border-l-2 border-l-warn-fg py-1.5 pl-2">
              <p className="text-sm text-fg">{item.rule}</p>
              <p className="num text-xs text-fg-2">{item.detail}</p>
            </li>
          ))}
        </ul>
      )}
      {total > items.length ? <Note>{t("alarmPerf.more", { shown: items.length, total })}</Note> : null}
    </Module>
  );
}

export function Anomalies({ data, describe }: { data: AlarmPerformance; describe: Describe }) {
  return (
    <div className="grid content-start gap-(--gap)">
      <RuleList
        title={t("alarmPerf.chattering.title")}
        empty={t("alarmPerf.chattering.none")}
        total={data.chattering_count}
        items={data.chattering.map((c) => ({
          id: `${c.rule.alert_rule_id}-${c.window_start}`,
          rule: describe(c.rule),
          detail: t("alarmPerf.chattering.item", { n: c.count, when: formatDateTime(c.window_start) }),
        }))}
      />
      <RuleList
        title={t("alarmPerf.standing.title")}
        empty={t("alarmPerf.standing.none")}
        total={data.standing_count}
        items={data.standing.map((s) => ({
          id: s.alert_id,
          rule: describe(s.rule),
          detail: t("alarmPerf.standing.item", { when: formatDateTime(s.opened_at) }),
        }))}
      />
    </div>
  );
}
