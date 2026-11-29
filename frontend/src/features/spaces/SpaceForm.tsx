// Alta y edición del espacio (FE-80, FE-106): nombre, tipo, aforo, zona horaria, descripción, horario por día, visibilidad y estado.
// Alta desde plantilla (FE-81, SPEC-030 R6): el selector rellena los campos generales y envía `template_id`.
// Base: el formulario de alta de espacio del MVP (feat/panel-moderno), en <dialog> nativo con validación por campo y resumen de errores.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { X } from "lucide-react";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import {
  createSpace,
  updateSpace,
  WriteError,
  type Space,
  type SpaceKind,
  type SpaceStatus,
  type SpaceWrite,
} from "./api";
import { DAYS, DEFAULT_HOURS, formatIntervals, parseIntervals, readHours, type Day, type OpeningHours } from "./hours";
import { NativeSelect } from "./NativeSelect";
import { Field } from "../../components/ui/Field";
import type { SpaceTemplate } from "./TemplateApi";
import { TemplatePicker } from "./TemplatePicker";

const KINDS: SpaceKind[] = ["court", "slab", "park", "pool", "other"];
const STATUSES: SpaceStatus[] = ["draft", "active", "archived"];
const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg aria-invalid:border-critical";

type Errores = Partial<Record<string, string>>;

export function SpaceForm({
  space,
  open,
  onClose,
}: {
  space: Space | null;
  open: boolean;
  onClose: (msg?: string) => void;
}) {
  const qc = useQueryClient();
  const dialogo = useRef<HTMLDialogElement>(null);
  const [f, setF] = useState(() => valoresDe(space));
  const [errores, setErrores] = useState<Errores>({});
  const [archivada, setArchivada] = useState(false);
  useEffect(() => {
    const d = dialogo.current;
    if (!d) return;
    if (open && !d.open) {
      setF(valoresDe(space));
      setErrores({});
      setArchivada(false);
      d.showModal();
    }
    if (!open && d.open) d.close();
  }, [open, space]);

  const guardar = useMutation({
    mutationFn: (body: SpaceWrite) => (space ? updateSpace(space.space_id, body) : createSpace(body)),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: ["catalog"] });
      onClose(t(space ? "spaces.form.saved" : "spaces.form.created"));
    },
    onError: (e) => {
      const plantilla = e instanceof WriteError && e.problem.code === "template_archived";
      setArchivada(plantilla);
      setErrores({
        form: plantilla
          ? t("templates.pick.archived")
          : e instanceof WriteError && e.status === 409
            ? t("spaces.form.err.conflict")
            : t("spaces.form.err.server"),
      });
    },
  });

  const enviar = (e: FormEvent) => {
    e.preventDefault();
    const err: Errores = {};
    const nombre = f.name.trim();
    if (!nombre || nombre.length > 80) err.name = t("spaces.form.err.name");
    const aforo = Number(f.capacity);
    if (!Number.isInteger(aforo) || aforo < 1 || aforo > 100_000) err.capacity = t("spaces.form.err.capacity");
    if (f.description.length > 2000) err.description = t("spaces.form.err.description");
    const horario: OpeningHours = {};
    for (const d of DAYS) {
      const r = parseIntervals(f.hours[d]);
      if (r.problem) err[`h-${d}`] = t(`spaces.form.err.hours.${r.problem}`);
      else horario[d] = r.tramos;
    }
    setErrores(Object.keys(err).length ? { ...err, form: t("spaces.form.err.summary") } : {});
    if (Object.keys(err).length) return;
    guardar.mutate({
      name: nombre,
      kind: f.kind,
      capacity: aforo,
      timezone: f.timezone.trim() || "America/Lima",
      description: f.description.trim() || null,
      opening_hours: horario as SpaceWrite["opening_hours"],
      public_data_enabled: f.public,
      status: f.status,
      ...(!space && f.template ? { template_id: f.template } : {}),
    });
  };
  const inv = (k: string) => ({
    "aria-invalid": Boolean(errores[k]) || undefined,
    "aria-describedby": errores[k] ? `f-${k}-err` : undefined,
  });

  return (
    <dialog
      ref={dialogo}
      aria-labelledby="space-form-title"
      onClose={() => onClose()}
      className="m-auto max-h-[calc(100vh-2rem)] w-[min(40rem,calc(100vw-2rem))] overflow-y-auto rounded-card border border-border bg-surface p-(--pad-card) text-fg shadow-overlay backdrop:bg-black/40 open:motion-fade"
    >
      <form onSubmit={enviar} noValidate className="flex flex-col gap-3">
        <div className="flex items-start justify-between gap-2">
          <h2 id="space-form-title" className="text-base font-semibold">
            {space ? t("spaces.form.editTitle", { name: space.name }) : t("spaces.form.newTitle")}
          </h2>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            aria-label={t("spaces.form.close")}
            onClick={() => onClose()}
          >
            <X size={16} aria-hidden="true" />
          </Button>
        </div>
        {errores.form ? (
          <p role="alert" className="rounded-inner bg-critical-bg px-3 py-2 text-sm text-critical-fg">
            {errores.form}
          </p>
        ) : null}
        {space ? null : (
          <TemplatePicker
            value={f.template}
            archived={archivada}
            onPick={(tpl) => {
              setArchivada(false);
              setF(tpl ? desdePlantilla(f, tpl) : { ...f, template: "" });
            }}
          />
        )}
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id="f-name" label={t("spaces.form.name")} error={errores.name}>
            <input
              id="f-name"
              value={f.name}
              maxLength={80}
              onChange={(e) => setF({ ...f, name: e.target.value })}
              className={INPUT}
              {...inv("name")}
            />
          </Field>
          <Field id="f-kind" label={t("spaces.form.kind")}>
            <NativeSelect
              id="f-kind"
              value={f.kind}
              onChange={(e) => setF({ ...f, kind: e.target.value as SpaceKind })}
            >
              {KINDS.map((k) => (
                <option key={k} value={k}>
                  {t(`about.kind.${k}`)}
                </option>
              ))}
            </NativeSelect>
          </Field>
          <Field id="f-capacity" label={t("spaces.form.capacity")} error={errores.capacity}>
            <input
              id="f-capacity"
              inputMode="numeric"
              value={f.capacity}
              onChange={(e) => setF({ ...f, capacity: e.target.value })}
              className={`num ${INPUT}`}
              {...inv("capacity")}
            />
          </Field>
          <Field id="f-timezone" label={t("spaces.form.timezone")}>
            <input
              id="f-timezone"
              value={f.timezone}
              onChange={(e) => setF({ ...f, timezone: e.target.value })}
              className={INPUT}
            />
          </Field>
        </div>
        <Field
          id="f-description"
          label={t("spaces.form.description")}
          hint={t("spaces.form.descriptionHint")}
          error={errores.description}
        >
          <textarea
            id="f-description"
            rows={3}
            value={f.description}
            onChange={(e) => setF({ ...f, description: e.target.value })}
            className="w-full rounded-control border border-border-strong bg-surface px-2.5 py-1.5 text-base text-fg aria-invalid:border-critical"
            {...inv("description")}
          />
        </Field>
        <fieldset className="flex flex-col gap-2">
          <legend className="text-sm font-medium text-fg">{t("spaces.form.hours")}</legend>
          <p className="text-xs text-fg-2">{t("spaces.form.hoursHint")}</p>
          <div className="grid gap-x-3 gap-y-1.5 sm:grid-cols-2">
            {DAYS.map((d) => (
              <div key={d} className="grid grid-cols-[6rem_1fr] items-center gap-2">
                <label htmlFor={`f-h-${d}`} className="text-sm text-fg-2">
                  {t(`spaces.day.${d}`)}
                </label>
                <input
                  id={`f-h-${d}`}
                  value={f.hours[d]}
                  placeholder={t("spaces.closed")}
                  onChange={(e) => setF({ ...f, hours: { ...f.hours, [d]: e.target.value } })}
                  className={`num ${INPUT}`}
                  {...inv(`h-${d}`)}
                />
                {errores[`h-${d}`] ? (
                  <p id={`f-h-${d}-err`} className="col-start-2 text-xs text-critical-fg">
                    {errores[`h-${d}`]}
                  </p>
                ) : null}
              </div>
            ))}
          </div>
        </fieldset>
        <div className="grid gap-3 sm:grid-cols-2">
          <label className="flex items-center gap-2 text-sm text-fg">
            <input
              type="checkbox"
              checked={f.public}
              onChange={(e) => setF({ ...f, public: e.target.checked })}
              className="size-4 accent-(--accent)"
            />
            {t("spaces.form.public")}
          </label>
          {space ? (
            <Field id="f-status" label={t("spaces.form.status")}>
              <NativeSelect
                id="f-status"
                value={f.status}
                onChange={(e) => setF({ ...f, status: e.target.value as SpaceStatus })}
              >
                {STATUSES.map((s) => (
                  <option key={s} value={s}>
                    {t(`spaces.status.${s}`)}
                  </option>
                ))}
              </NativeSelect>
            </Field>
          ) : null}
        </div>
        <div className="flex justify-end gap-2">
          <Button type="button" variant="outline" onClick={() => onClose()}>
            {t("spaces.form.cancel")}
          </Button>
          <Button type="submit" disabled={guardar.isPending}>
            {space ? t("spaces.form.save") : t("spaces.form.create")}
          </Button>
        </div>
      </form>
    </dialog>
  );
}

function valoresDe(s: Space | null) {
  const h = s ? readHours(s.opening_hours) : DEFAULT_HOURS;
  return {
    name: s?.name ?? "",
    kind: (s?.kind ?? "court") as SpaceKind,
    capacity: s?.capacity ? String(s.capacity) : "",
    timezone: s?.timezone ?? "America/Lima",
    description: s?.description ?? "",
    public: s?.public_data_enabled ?? false,
    status: (s?.status ?? "draft") as SpaceStatus,
    hours: Object.fromEntries(DAYS.map((d) => [d, formatIntervals(h[d])])) as Record<Day, string>,
    template: "",
  };
}

/** Copia del perfil de la plantilla los campos que el formulario muestra; el resto lo copia el servidor. */
function desdePlantilla(f: ReturnType<typeof valoresDe>, tpl: SpaceTemplate): ReturnType<typeof valoresDe> {
  const p = tpl.profile;
  const h = readHours(p.opening_hours);
  return {
    ...f,
    template: tpl.template_id ?? "",
    kind: p.space_kind as SpaceKind,
    capacity: String(p.capacity),
    timezone: p.timezone,
    hours: Object.fromEntries(DAYS.map((d) => [d, formatIntervals(h[d])])) as Record<Day, string>,
  };
}
