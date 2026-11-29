// Perfiles de modo (FE-59): qué intervalos y pantalla trae cada modo; solo el administrador los edita, con vista previa
// de los cambios antes de guardar (idea del editor del Shadow del MVP) y aviso si otra persona los cambió.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Pencil, SlidersHorizontal } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { problemCode } from "../identity/http";
import { Module, Toast } from "../notifications/parts";
import { listModeProfiles, updateModeProfile, type NodeModeProfile } from "./fleetApi";
import {
  describeChanges,
  describeValue,
  toDraft,
  validateProfile,
  type NumericField,
  type ProfileDraft,
} from "./profileModel";

const KEY = ["devices", "mode-profiles"] as const;
const CAMPO = "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg";
const COLUMNAS = ["reading_interval_s", "heartbeat_interval_s", "capture_interval_s", "display_template"] as const;
const CABECERA = {
  reading_interval_s: "fleetOps.profiles.reading",
  heartbeat_interval_s: "fleetOps.profiles.heartbeat",
  capture_interval_s: "fleetOps.profiles.capture",
  display_template: "fleetOps.profiles.display",
} as const;
const NUMERICOS: [NumericField, "readingField" | "heartbeatField" | "captureField"][] = [
  ["reading_interval_s", "readingField"],
  ["heartbeat_interval_s", "heartbeatField"],
  ["capture_interval_s", "captureField"],
];

function Editor({ profile, onClose }: { profile: NodeModeProfile; onClose: (saved: boolean) => void }) {
  const cliente = useQueryClient();
  const antes = toDraft(profile);
  const [draft, setDraft] = useState<ProfileDraft>(antes);
  const errores = validateProfile(draft);
  const cambios = describeChanges(antes, draft);
  const guardar = useMutation({
    mutationFn: () => updateModeProfile(profile.mode, { ...draft, expected_version: profile.version }),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: KEY });
      onClose(true);
    },
    onError: () => void cliente.invalidateQueries({ queryKey: KEY }),
  });
  const poner = (campo: NumericField, texto: string) =>
    setDraft((d) => ({
      ...d,
      [campo]: texto === "" && campo === "capture_interval_s" ? null : Number(texto || Number.NaN),
    }));
  return (
    <Dialog
      open
      size="md"
      title={t("fleetOps.profiles.editTitle", { mode: t(`fleetOps.mode.${profile.mode}`) })}
      onClose={() => onClose(false)}
      onSubmit={() => {
        if (Object.keys(errores).length === 0 && cambios.length > 0) guardar.mutate();
      }}
      footer={
        <>
          <Button type="button" variant="outline" onClick={() => onClose(false)}>
            {t("fleetOps.profiles.cancel")}
          </Button>
          <Button type="submit" disabled={guardar.isPending || cambios.length === 0 || Object.keys(errores).length > 0}>
            {t("fleetOps.profiles.save")}
          </Button>
        </>
      }
    >
      <div className="grid gap-2 sm:grid-cols-3">
        {NUMERICOS.map(([campo, rotulo]) => (
          <Field
            key={campo}
            id={`perfil-${campo}`}
            label={t(`fleetOps.profiles.${rotulo}`)}
            hint={campo === "capture_interval_s" ? t("fleetOps.profiles.captureHint") : undefined}
            error={errores[campo]}
          >
            <input
              id={`perfil-${campo}`}
              inputMode="numeric"
              value={draft[campo] === null || Number.isNaN(draft[campo]) ? "" : String(draft[campo])}
              onChange={(e) => poner(campo, e.target.value.replace(/\D/g, ""))}
              aria-invalid={Boolean(errores[campo])}
              aria-describedby={errores[campo] ? `perfil-${campo}-err` : undefined}
              className={CAMPO}
            />
          </Field>
        ))}
      </div>
      <Field id="perfil-pantalla" label={t("fleetOps.profiles.display")}>
        <select
          id="perfil-pantalla"
          value={draft.display_template}
          onChange={(e) =>
            setDraft((d) => ({ ...d, display_template: e.target.value as ProfileDraft["display_template"] }))
          }
          className={CAMPO}
        >
          {(["standard", "event", "maintenance"] as const).map((v) => (
            <option key={v} value={v}>
              {t(`fleetOps.profiles.display.${v}`)}
            </option>
          ))}
        </select>
      </Field>
      <div role="status" className="rounded-control bg-sunken p-2 text-sm text-fg-2">
        <p className="font-medium text-fg">{t("fleetOps.profiles.changes")}</p>
        {cambios.length === 0 ? (
          <p>{t("fleetOps.profiles.noChanges")}</p>
        ) : (
          <ul className="num">
            {cambios.map((c) => (
              <li key={c.field}>{t("fleetOps.profiles.change", { field: c.field, from: c.from, to: c.to })}</li>
            ))}
          </ul>
        )}
      </div>
      {guardar.isError ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(
            problemCode(guardar.error) === "version_conflict"
              ? "fleetOps.profiles.conflict"
              : "fleetOps.profiles.saveError",
          )}
        </p>
      ) : null}
    </Dialog>
  );
}

export function ModeProfiles({ editable }: { editable: boolean }) {
  const perfiles = useQuery({ queryKey: KEY, queryFn: ({ signal }) => listModeProfiles({ signal }) });
  const [editando, setEditando] = useState<NodeModeProfile["mode"] | null>(null);
  const [guardado, setGuardado] = useState(false);
  const abierto = perfiles.data?.find((p) => p.mode === editando);
  return (
    <Module title={t("fleetOps.profiles.title")} hint={t("fleetOps.profiles.hint")} icon={SlidersHorizontal}>
      {perfiles.status === "pending" ? (
        <Skeleton className="h-28" />
      ) : perfiles.status === "error" ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("fleetOps.profiles.error")}
        </p>
      ) : (
        <ul className="grid gap-(--gap) sm:grid-cols-3">
          {perfiles.data.map((p) => (
            <li key={p.mode} className="grid content-start gap-1 rounded-inner border border-border p-2">
              <div className="flex items-center justify-between gap-2">
                <span className="text-sm font-semibold text-fg">{t(`fleetOps.mode.${p.mode}`)}</span>
                {editable ? (
                  <Button
                    variant="ghost"
                    size="icon"
                    aria-label={t("fleetOps.profiles.editName", { mode: t(`fleetOps.mode.${p.mode}`) })}
                    onClick={() => {
                      setGuardado(false);
                      setEditando(p.mode);
                    }}
                  >
                    <Pencil size={14} aria-hidden="true" />
                  </Button>
                ) : null}
              </div>
              <dl className="num grid grid-cols-[1fr_auto] gap-x-2 text-sm">
                {COLUMNAS.map((c) => (
                  <div key={c} className="contents">
                    <dt className="text-fg-2">{t(CABECERA[c])}</dt>
                    <dd className="text-right text-fg">{describeValue(c, toDraft(p))}</dd>
                  </div>
                ))}
              </dl>
            </li>
          ))}
        </ul>
      )}
      <Toast text={guardado ? t("fleetOps.profiles.saved") : null} collapse />
      {abierto ? (
        <Editor
          key={abierto.mode}
          profile={abierto}
          onClose={(ok) => {
            setGuardado(ok);
            setEditando(null);
          }}
        />
      ) : null}
    </Module>
  );
}
