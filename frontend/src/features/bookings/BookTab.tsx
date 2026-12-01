// Reservar (FE-01, FE-02, FE-22): días que permite la política, franjas del día con su estado y condición esperada,
// y un resumen lateral donde se elige duración y personas antes de confirmar, se repite cada semana (FE-07) o, si la
// franja está ocupada, se pide aviso (FE-05). Base: BookingWizard del MVP, adaptado.
import { RefreshCw } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module, ModuleNote } from "../../routes/panel/Module";
import { usePrefs } from "../../theme/usePrefs";
import type { SpaceSummary } from "../../api/endpoints";
import type { BookingPolicy, ConditionCode } from "./api";
import { useAvailability, useClosures, useCreateReservation, useMine } from "./hooks";
import {
  addDays,
  bookableDays,
  conditionCodes,
  describeError,
  durationOptions,
  formatDay,
  formatTime,
  suggestSlots,
  type Message,
} from "./model";
import { Proximas, Reglas, Resumen } from "./BookSide";
import { ConditionsSkeleton, NowBlock, SuggestedSlots, VariableFilter } from "./conditions";
import { Notice } from "./parts";
import { SeriesForm, SeriesOutcome } from "./SeriesForm";
import type { SeriesResult } from "./series";
import { Legend, SlotGrid, SlotGridSkeleton, viewOf } from "./SlotGrid";
import { WaitCard } from "./WaitCard";

interface Props {
  space: SpaceSummary;
  tz: string;
  capacity?: number;
  policy: BookingPolicy;
  today: string;
  day: string;
  now: number;
  onDay: (fecha: string) => void;
  onMine: () => void;
}

export function BookTab({ space, tz, capacity, policy, today, day, now, onDay, onMine }: Props) {
  const hour12 = usePrefs().hourFormat === "12h";
  const hora = (iso: string) => formatTime(iso, tz, hour12);
  const dias = bookableDays(today, policy.max_advance_days);
  const disponibilidad = useAvailability(space.space_id, day);
  const cierres = useClosures(space.space_id, day, 1, tz);
  const mine = useMine();
  const crear = useCreateReservation(space.space_id);

  const [inicio, setInicio] = useState<number | null>(null);
  const [cantidad, setCantidad] = useState(0);
  const [personas, setPersonas] = useState(1);
  const [error, setError] = useState<Message | null>(null);
  const [hecho, setHecho] = useState<{ day: string; from: string; to: string } | null>(null);
  const [repetir, setRepetir] = useState(false);
  const [serie, setSerie] = useState<SeriesResult | null>(null);
  const [espera, setEspera] = useState<number | null>(null);
  const [variables, setVariables] = useState<ConditionCode[]>([]);

  const mias = (mine.data ?? []).filter((r) => r.space_id === space.space_id && r.status === "confirmed");
  const franjas = (disponibilidad.data?.slots ?? []).filter((s) => s.status !== "outside_hours");
  const vistas = franjas.map((s) => viewOf(s, now, mias, cierres.data ?? []));
  const libres = vistas.filter((v) => v === "free").length;
  const opciones = inicio === null ? [] : durationOptions(franjas, inicio, policy);
  const tope = capacity && capacity > 0 ? capacity : 1000;
  const codigos = conditionCodes(franjas);
  const elegidas = variables.filter((c) => codigos.includes(c));
  const vigentes = disponibilidad.data?.current ?? [];

  const limpiar = () => {
    setInicio(null);
    setCantidad(0);
    setRepetir(false);
    setEspera(null);
  };
  const elegirDia = (fecha: string) => {
    limpiar();
    setError(null);
    setHecho(null);
    setSerie(null);
    onDay(fecha);
  };
  const elegir = (i: number) => {
    const ops = durationOptions(franjas, i, policy);
    setInicio(i);
    setCantidad(ops[0] ?? 0);
    setError(null);
    setHecho(null);
    setSerie(null);
    setEspera(null);
  };
  const esperar = (i: number) => {
    limpiar();
    setError(null);
    setHecho(null);
    setSerie(null);
    setEspera(i);
  };
  const confirmar = () => {
    if (inicio === null || !cantidad) return;
    const desde = franjas[inicio];
    const hasta = franjas[inicio + cantidad - 1];
    crear.mutate(
      { starts_at: desde.starts_at, ends_at: hasta.ends_at, party_size: personas },
      {
        onSuccess: (r) => {
          setHecho({ day, from: hora(r.starts_at ?? desde.starts_at), to: hora(r.ends_at ?? hasta.ends_at) });
          limpiar();
        },
        onError: (e) => {
          const m = describeError(e, policy, capacity);
          setError(m);
          if (m.key === "bookings.error.slotTaken") limpiar();
        },
      },
    );
  };

  const rotuloDia = (fecha: string) =>
    fecha === today ? t("bookings.days.today") : fecha === addDays(today, 1) ? t("bookings.days.tomorrow") : null;
  const conteo =
    libres === 0
      ? t("bookings.slots.freeCount.none")
      : libres === 1
        ? t("bookings.slots.freeCount.one")
        : t("bookings.slots.freeCount.other", { n: libres });

  let rejilla;
  if (disponibilidad.status === "pending") rejilla = <SlotGridSkeleton />;
  else if (disponibilidad.status === "error")
    rejilla = (
      <ModuleNote
        title={t("bookings.loadError.title")}
        hint={t("bookings.loadError.hint")}
        action={
          <Button variant="outline" onClick={() => void disponibilidad.refetch()}>
            {t("state.retry")}
          </Button>
        }
      />
    );
  else if (franjas.length === 0)
    rejilla = <ModuleNote title={t("bookings.slots.closedDay")} hint={t("bookings.slots.closedDayHint")} />;
  else
    rejilla = (
      <SlotGrid
        slots={franjas}
        views={vistas}
        start={inicio}
        count={cantidad}
        hora={hora}
        onPick={elegir}
        onWait={policy.waitlist_enabled ? esperar : undefined}
        waiting={espera}
        selected={elegidas}
      />
    );

  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_20rem]">
      <div className="flex min-w-0 flex-col gap-(--gap)">
        <div role="group" aria-label={t("bookings.days.label")} className="flex snap-x gap-2 overflow-x-auto pb-1">
          {dias.map((fecha) => {
            const activo = fecha === day;
            const extra = rotuloDia(fecha);
            return (
              <button
                key={fecha}
                type="button"
                aria-pressed={activo}
                onClick={() => elegirDia(fecha)}
                className={cn(
                  "flex min-w-16 shrink-0 snap-start flex-col items-center rounded-control border px-2 py-1.5 transition-[background-color,border-color,transform] duration-(--dur-fast) ease-spazia motion-safe:active:scale-[0.97]",
                  activo
                    ? "border-accent bg-accent text-on-accent"
                    : "border-border-strong bg-surface text-fg hover:bg-hover",
                )}
              >
                <span className={cn("text-xs capitalize", activo ? "text-on-accent" : "text-fg-2")}>
                  {extra ?? formatDay(fecha, "weekday")}
                </span>
                <span className="num text-title leading-tight">
                  <span className="sr-only"> </span>
                  {formatDay(fecha, "number")}
                </span>
                {/* El mes junto al número: «mar. 1» sola se lee como martes o como marzo. */}
                <span aria-hidden="true" className={cn("text-xs", activo ? "text-on-accent" : "text-fg-2")}>
                  {formatDay(fecha, "month")}
                </span>
                {/* Nombre accesible = texto visible + la fecha completa, solo para lectores de pantalla (WCAG 2.5.3). */}
                <span className="sr-only">{`, ${formatDay(fecha, "long")}`}</span>
              </button>
            );
          })}
        </div>

        {disponibilidad.status === "pending" ? <ConditionsSkeleton /> : null}
        {vigentes.length > 0 ? <NowBlock current={vigentes} hora={hora} /> : null}
        {franjas.length > 0 && codigos.length > 0 ? (
          <SuggestedSlots
            slots={franjas}
            suggestions={suggestSlots(franjas, now, policy)}
            selected={inicio}
            hora={hora}
            onPick={elegir}
          />
        ) : null}

        <Module
          title={t("bookings.slots.title", { day: formatDay(day, "long") })}
          actions={
            <div className="flex items-center gap-2">
              {/* El conteo ocupa siempre su lugar: aparecer al cargar no desplaza el encabezado (CLS). */}
              <span className="min-w-[9rem] text-right text-sm text-fg-2" aria-live="polite">
                {disponibilidad.status === "success" && franjas.length > 0 ? conteo : ""}
              </span>
              <Button
                variant="ghost"
                size="icon"
                aria-label={t("bookings.slots.refresh")}
                onClick={() => void disponibilidad.refetch()}
              >
                <RefreshCw
                  size={14}
                  aria-hidden="true"
                  className={disponibilidad.isFetching ? "motion-safe:animate-spin" : undefined}
                />
              </Button>
            </div>
          }
        >
          {codigos.length > 0 ? <VariableFilter codes={codigos} selected={elegidas} onChange={setVariables} /> : null}
          {rejilla}
          <Legend />
        </Module>
      </div>

      <aside className="flex min-w-0 flex-col gap-(--gap)">
        <Module title={t("bookings.summary.title")} className="lg:sticky lg:top-0">
          {serie ? (
            <SeriesOutcome result={serie} tz={tz} hour12={hour12} onDone={() => setSerie(null)} onMine={onMine} />
          ) : espera !== null && franjas[espera] ? (
            <WaitCard
              key={franjas[espera].starts_at}
              spaceId={space.space_id}
              slot={franjas[espera]}
              day={day}
              hora={hora}
              onClose={() => setEspera(null)}
            />
          ) : hecho ? (
            <div className="flex flex-col gap-2">
              <Notice
                kind="ok"
                message={{
                  key: "bookings.done.body",
                  params: { day: formatDay(hecho.day, "long"), from: hecho.from, to: hecho.to },
                }}
              />
              <div className="flex flex-wrap gap-2">
                <Button onClick={onMine}>{t("bookings.done.mine")}</Button>
                <Button variant="outline" onClick={() => setHecho(null)}>
                  {t("bookings.done.another")}
                </Button>
              </div>
            </div>
          ) : inicio === null ? (
            <>
              {error ? <Notice kind="error" message={error} /> : null}
              <ModuleNote title={t("bookings.summary.empty")} hint={t("bookings.summary.emptyHint")} />
            </>
          ) : (
            <Resumen
              slots={franjas}
              inicio={inicio}
              cantidad={cantidad}
              opciones={opciones}
              policy={policy}
              personas={personas}
              tope={tope}
              error={error}
              busy={crear.isPending}
              day={day}
              hora={hora}
              onCantidad={setCantidad}
              onPersonas={setPersonas}
              onConfirm={confirmar}
              onClear={() => {
                limpiar();
                setError(null);
              }}
              repeat={repetir}
              onRepeat={setRepetir}
              series={(minutos, personasMal) => (
                <SeriesForm
                  key={franjas[inicio].starts_at}
                  spaceId={space.space_id}
                  day={day}
                  tz={tz}
                  startsAt={franjas[inicio].starts_at}
                  minutes={minutos}
                  party={personas}
                  partyInvalid={personasMal}
                  onResult={(r) => {
                    limpiar();
                    setSerie(r);
                  }}
                  onClear={limpiar}
                />
              )}
            />
          )}
        </Module>

        <Module title={t("bookings.rules.title")}>
          <Reglas policy={policy} />
        </Module>

        <Module
          title={t("bookings.upcoming.title")}
          actions={
            <Button variant="ghost" onClick={onMine}>
              {t("bookings.upcoming.all")}
            </Button>
          }
        >
          <Proximas lista={mias} now={now} hora={hora} tz={tz} />
        </Module>
      </aside>
    </div>
  );
}
