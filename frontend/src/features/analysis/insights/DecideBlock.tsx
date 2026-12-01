// «Para decidir»: franjas favorables y críticas del horario y acciones sugeridas con enlace a donde se hacen.
import { Compass } from "lucide-react";
import { Link } from "react-router";
import { useMe } from "../../../app/useSession";
import { t } from "../../../i18n";
import { Block, Note } from "./Block";
import { decide, type ActionId, type Slot } from "./decide";
import * as f from "./format";
import type { SpaceAnalysis } from "./types";

const LINKS: Partial<Record<ActionId, { to: string; label: "reschedule" | "capacity" | "alert"; admin?: boolean }>> = {
  reschedule: { to: "/bookings", label: "reschedule" },
  capacity: { to: "/admin/spaces", label: "capacity", admin: true },
  alert: { to: "/ops/alerts?tab=rules", label: "alert" },
};

function Slots({ title, slots, empty }: { title: string; slots: Slot[]; empty: string }) {
  return (
    <section className="flex min-w-0 flex-col gap-1">
      <h3 className="text-sm font-semibold text-fg">{title}</h3>
      {slots.length ? (
        <ul className="grid gap-1">
          {slots.map((s) => (
            <li key={s.from} className="rounded-control bg-sunken px-2 py-1.5 text-sm">
              <p className="num font-medium text-fg">{f.hourSpan(s.from, s.to)}</p>
              <p className="num text-xs text-fg-2">
                {s.conditions.length ? s.conditions.map((c) => f.kindName(c)).join(", ") : t("insights.decide.clear")}
                {s.people === null
                  ? ""
                  : ` · ${t("insights.decide.people", { value: f.amount(s.people, "occupancy") })}`}
              </p>
            </li>
          ))}
        </ul>
      ) : (
        <Note>{empty}</Note>
      )}
    </section>
  );
}

export function Decide({ a }: { a: SpaceAnalysis }) {
  const { role } = useMe();
  const d = decide(a);
  return (
    <Block
      id="decide"
      icon={Compass}
      title={t("insights.decide.title")}
      hint={t("insights.decide.hint")}
      a={a}
      uses={["uv", "temperature", "heat_index", "humidity"]}
    >
      {d.hours ? (
        <>
          <div className="grid items-start gap-3 md:grid-cols-2">
            <Slots
              title={t("insights.decide.favourable")}
              slots={d.favourable}
              empty={t("insights.decide.noFavourable")}
            />
            <Slots title={t("insights.decide.critical")} slots={d.critical} empty={t("insights.decide.noCritical")} />
          </div>
          {d.actions.length ? (
            <section className="flex flex-col gap-1">
              <h3 className="text-sm font-semibold text-fg">{t("insights.decide.actions")}</h3>
              <ul className="grid gap-1">
                {d.actions.map((id) => {
                  const link = LINKS[id];
                  return (
                    <li key={id} className="flex flex-wrap items-center gap-x-3 text-sm text-fg">
                      <span>{t(`insights.decide.action.${id}`)}</span>
                      {link && (!link.admin || role === "admin") ? (
                        <Link
                          className="inline-flex min-h-6 items-center text-accent underline underline-offset-2"
                          to={link.to}
                        >
                          {t(`insights.decide.go.${link.label}`)}
                        </Link>
                      ) : null}
                    </li>
                  );
                })}
              </ul>
            </section>
          ) : null}
          <p className="num text-xs text-fg-3">{t("insights.decide.basis", { n: d.hours })}</p>
        </>
      ) : (
        <Note>{t("insights.decide.noData")}</Note>
      )}
    </Block>
  );
}
