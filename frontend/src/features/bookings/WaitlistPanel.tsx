// Lista de espera (FE-05): oferta destacada con su vencimiento (aceptar o dejar pasar) y las esperas de la persona.
import { BellRing } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { t } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { usePrefs } from "../../theme/usePrefs";
import { span } from "./BookSide";
import { describeError, formatDay, formatTime, zoneDate, type Message } from "./model";
import { Notice, Tag } from "./parts";
import {
  activeEntries,
  isLiveOffer,
  minutesLeft,
  useMyWaitlist,
  useWaitlistAction,
  type WaitlistEntry,
} from "./waitlist";

/** Datos comunes de una entrada: nombre del espacio, de qué se espera y enlace al evento si lo es. */
function useDescribe(tz: string) {
  const hour12 = usePrefs().hourFormat === "12h";
  const { todos } = useSpaces();
  const hora = (iso: string) => formatTime(iso, tz, hour12);
  return {
    hora,
    describir: (e: WaitlistEntry) => {
      const espacio = todos.find((s) => s.space_id === e.space_id);
      const que =
        e.starts_at && e.ends_at
          ? `${formatDay(zoneDate(Date.parse(e.starts_at), tz), "short")}, ${t("bookings.summary.range", { from: hora(e.starts_at), to: hora(e.ends_at) })}`
          : t("bookings.wait.event");
      const enlace =
        e.event_id && espacio && espacio.status !== "archived"
          ? `/events?${new URLSearchParams({ [SPACE_PARAM]: espacio.slug, event: e.event_id })}`
          : null;
      return { espacio: espacio?.name ?? "", que, enlace };
    },
  };
}

function useAct() {
  const accion = useWaitlistAction();
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const actuar = (entry: WaitlistEntry, action: "accept" | "leave") => {
    setAviso(null);
    accion.mutate(
      { entry, action },
      {
        onSuccess: () =>
          setAviso({
            kind: "ok",
            message: { key: action === "accept" ? "bookings.wait.accepted" : "bookings.wait.leftDone" },
          }),
        onError: (e) => setAviso({ kind: "error", message: describeError(e) }),
      },
    );
  };
  return { actuar, aviso, busy: accion.isPending };
}

/** Banda superior mientras haya un lugar ofrecido: lo que se ofrece, cuánto queda y las dos salidas. */
export function OfferBanner({ tz, now }: { tz: string; now: number }) {
  const lista = useMyWaitlist();
  const { hora, describir } = useDescribe(tz);
  const { actuar, aviso, busy } = useAct();
  const ofertas = (lista.data ?? []).filter((e) => isLiveOffer(e, now));

  return (
    <>
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
      {ofertas.map((e) => {
        const d = describir(e);
        const quedan = e.offer_expires_at ? minutesLeft(e.offer_expires_at, now) : null;
        return (
          <section
            key={e.waitlist_entry_id}
            aria-label={t("bookings.wait.offerTitle")}
            className="flex flex-wrap items-center gap-x-4 gap-y-2 rounded-card border border-accent bg-accent-soft p-(--pad-card) datum-flash"
          >
            <BellRing size={16} aria-hidden="true" className="text-fg" />
            <div className="min-w-0 flex-1 basis-60">
              <h2 className="text-base font-semibold text-fg">{t("bookings.wait.offerTitle")}</h2>
              <p className="num text-sm text-fg">
                {d.que}
                {d.espacio ? ` · ${d.espacio}` : ""}
              </p>
              {e.offer_expires_at && quedan !== null ? (
                <p className="text-sm text-fg-2">
                  {quedan < 1
                    ? t("bookings.wait.expiresSoon")
                    : t("bookings.wait.expiresIn", { span: span(quedan), time: hora(e.offer_expires_at) })}
                </p>
              ) : null}
            </div>
            <div className="flex flex-wrap gap-2">
              <Button disabled={busy} onClick={() => actuar(e, "accept")}>
                {busy ? t("bookings.wait.accepting") : t("bookings.wait.accept")}
              </Button>
              <Button variant="ghost" disabled={busy} onClick={() => actuar(e, "leave")}>
                {t("bookings.wait.decline")}
              </Button>
              {d.enlace ? (
                <Button asChild variant="outline">
                  <Link to={d.enlace}>{t("bookings.wait.seeEvent")}</Link>
                </Button>
              ) : null}
            </div>
          </section>
        );
      })}
    </>
  );
}

export function WaitlistPanel({ tz, now, enabled }: { tz: string; now: number; enabled: boolean }) {
  const lista = useMyWaitlist();
  const { describir } = useDescribe(tz);
  const { actuar, aviso, busy } = useAct();
  const entradas = activeEntries(lista.data ?? [], now).filter((e) => e.status === "waiting");
  if (lista.status === "pending" || (!enabled && entradas.length === 0)) return null;

  return (
    <Module title={t("bookings.wait.listTitle")}>
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
      {lista.status === "error" ? (
        <Notice
          kind="error"
          message={{ key: "bookings.wait.loadError" }}
          action={
            <Button variant="ghost" onClick={() => void lista.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : entradas.length === 0 ? (
        <p className="text-sm text-fg-2">{t("bookings.wait.empty")}</p>
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {entradas.map((e) => {
            const d = describir(e);
            return (
              <li key={e.waitlist_entry_id} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-1.5 text-sm">
                <span className="num min-w-0 flex-1 basis-52 text-fg">
                  {d.que}
                  {d.espacio ? <span className="block text-xs text-fg-2">{d.espacio}</span> : null}
                </span>
                <Tag tone="nodata">
                  {e.position
                    ? t("bookings.wait.status.waitingPosition", { n: e.position })
                    : t("bookings.wait.status.waiting")}
                </Tag>
                {d.enlace ? (
                  <Button asChild variant="ghost">
                    <Link to={d.enlace}>{t("bookings.wait.seeEvent")}</Link>
                  </Button>
                ) : null}
                <Button
                  variant="ghost"
                  disabled={busy}
                  aria-label={`${t("bookings.wait.leave")}: ${d.que}`}
                  onClick={() => actuar(e, "leave")}
                >
                  {t("bookings.wait.leave")}
                </Button>
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}
