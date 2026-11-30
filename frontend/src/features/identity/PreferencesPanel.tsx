// Preferencias de interfaz con vista previa en vivo (FE-95, DLT-021) en tres módulos: Apariencia, Disposición y
// Tipografía y formato. Importado del MVP (configuracion/AppearanceCard) y adaptado a las opciones de Spazia y sus tokens.
import { LayoutPanelLeft, Palette, Type, type LucideIcon } from "lucide-react";
import { useId, type ReactNode } from "react";
import { t, type Key } from "../../i18n";
import { OPTIONS, backdropIds, type PrefKey, type Prefs } from "../../theme/prefs";
import { setPref } from "../../theme/store";
import { FontPicker } from "./FontPicker";
import { OptionGroup, type Option } from "./OptionGroup";
import {
  BackdropPreview,
  DensityPreview,
  DepthPreview,
  LayoutPreview,
  ModePreview,
  ShapePreview,
  SwatchPreview,
  TextSizePreview,
  WidthPreview,
} from "./Previews";
import "./registerMessages";

type Campo = Exclude<PrefKey, "sidebarCollapsed" | "preset" | "fontBody" | "fontDisplay">;

/** Opciones de un campo con su rótulo `pref.<campo>.<valor>` y, si la hay, su miniatura y su pista. */
function opciones<K extends Campo>(campo: K, extra?: (v: Prefs[K]) => Partial<Option<string>>): Option<string>[] {
  // Los fondos incluyen los opcionales registrados (FE-206); si se retiran, quedan solo los fijos.
  const valores: readonly string[] = campo === "backdrop" ? backdropIds() : OPTIONS[campo];
  return valores.map((v) => ({
    value: v,
    label: t(`pref.${campo}.${v}` as Key),
    ...extra?.(v as Prefs[K]),
  }));
}

function Grupo<K extends Campo>(props: {
  campo: K;
  prefs: Prefs;
  columns?: 2 | 3 | 4 | 5;
  extra?: (v: Prefs[K]) => Partial<Option<string>>;
}) {
  const { campo, prefs, columns, extra } = props;
  return (
    <OptionGroup
      label={t(`pref.${campo}` as Key)}
      description={t(`pref.${campo}Hint` as Key)}
      value={String(prefs[campo])}
      onChange={(v) => setPref(campo, v as Prefs[K])}
      columns={columns}
      options={opciones(campo, extra)}
    />
  );
}

function Modulo({
  icon: Icono,
  title,
  hint,
  children,
}: {
  icon: LucideIcon;
  title: string;
  hint: string;
  children: ReactNode;
}) {
  const id = useId();
  return (
    <section
      aria-labelledby={id}
      className="grid content-start gap-4 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Icono size={16} aria-hidden="true" />
        </span>
        <div className="min-w-0">
          <h2 id={id} className="text-base font-semibold text-fg">
            {title}
          </h2>
          <p className="text-xs text-fg-3">{hint}</p>
        </div>
      </div>
      <div className="grid gap-4 [&>*+*]:border-t [&>*+*]:border-border [&>*+*]:pt-4">{children}</div>
    </section>
  );
}

function Interruptor({
  label,
  hint,
  checked,
  onChange,
}: {
  label: string;
  hint: string;
  checked: boolean;
  onChange: (v: boolean) => void;
}) {
  const id = useId();
  return (
    <div className="flex items-center justify-between gap-3">
      <div className="min-w-0">
        <label htmlFor={id} className="text-sm font-semibold text-fg">
          {label}
        </label>
        <p className="text-xs text-fg-3">{hint}</p>
      </div>
      <button
        id={id}
        type="button"
        role="switch"
        aria-checked={checked}
        onClick={() => onChange(!checked)}
        className={`relative h-5 w-9 shrink-0 rounded-full border transition-colors duration-(--dur-fast) ease-spazia ${checked ? "border-accent bg-accent" : "border-border-strong bg-sunken"}`}
      >
        <span
          aria-hidden="true"
          className={`absolute top-0.5 left-0.5 size-3.5 rounded-full bg-surface shadow-card transition-transform duration-(--dur-base) ease-spazia ${checked ? "translate-x-4" : "translate-x-0"}`}
        />
      </button>
    </div>
  );
}

const MUESTRA = new Date(2026, 9, 12, 19, 5);

const FECHAS: Record<Prefs["dateFormat"], Intl.DateTimeFormatOptions> = {
  numeric: { day: "2-digit", month: "2-digit", year: "numeric" },
  short: { day: "numeric", month: "short" },
  long: { dateStyle: "long" },
};

/** Muestras de hora y fecha con una fecha fija, para comparar los formatos sin depender del reloj. */
function formato(prefs: Prefs) {
  const hora = (h12: boolean) =>
    new Intl.DateTimeFormat("es-PE", { hour: "numeric", minute: "2-digit", hour12: h12 }).format(MUESTRA);
  const fecha = (v: Prefs["dateFormat"]) => new Intl.DateTimeFormat("es-PE", FECHAS[v]).format(MUESTRA);
  return { hora, fecha, actual: `${fecha(prefs.dateFormat)}, ${hora(prefs.hourFormat === "12h")}` };
}

export function AppearanceModule({ prefs, dark }: { prefs: Prefs; dark: boolean }) {
  return (
    <Modulo icon={Palette} title={t("pref.appearance")} hint={t("pref.appearanceHint")}>
      <Grupo campo="mode" prefs={prefs} extra={(v) => ({ preview: <ModePreview kind={v} /> })} />
      <Grupo
        campo="accent"
        prefs={prefs}
        columns={5}
        extra={(v) => ({ preview: <SwatchPreview accent={v} dark={dark} /> })}
      />
      <Grupo campo="radius" prefs={prefs} extra={(v) => ({ preview: <ShapePreview attr="radius" value={v} /> })} />
      <Grupo
        campo="corner"
        prefs={prefs}
        columns={2}
        extra={(v) => ({ preview: <ShapePreview attr="corner" value={v} /> })}
      />
      <Grupo campo="depth" prefs={prefs} extra={(v) => ({ preview: <DepthPreview value={v} /> })} />
      <Grupo campo="backdrop" prefs={prefs} columns={2} extra={(v) => ({ preview: <BackdropPreview value={v} /> })} />
    </Modulo>
  );
}

export function LayoutModule({ prefs }: { prefs: Prefs }) {
  return (
    <Modulo icon={LayoutPanelLeft} title={t("pref.layout")} hint={t("pref.layoutHint")}>
      <Grupo campo="density" prefs={prefs} extra={(v) => ({ preview: <DensityPreview value={v} /> })} />
      <Grupo
        campo="sidebarLayout"
        prefs={prefs}
        columns={2}
        extra={(v) => ({ preview: <LayoutPreview floating={v === "floating"} /> })}
      />
      <Interruptor
        label={t("pref.sidebarCollapsed")}
        hint={t("pref.sidebarCollapsedHint")}
        checked={prefs.sidebarCollapsed}
        onChange={(v) => setPref("sidebarCollapsed", v)}
      />
      <Grupo
        campo="contentWidth"
        prefs={prefs}
        columns={2}
        extra={(v) => ({ preview: <WidthPreview centered={v === "centered"} /> })}
      />
      <Grupo campo="motion" prefs={prefs} extra={(v) => ({ hint: t(`pref.motion.${v}Hint` as Key) })} />
    </Modulo>
  );
}

export function TypographyModule({ prefs }: { prefs: Prefs }) {
  const f = formato(prefs);
  return (
    <Modulo icon={Type} title={t("pref.typography")} hint={t("pref.typographyHint")}>
      <FontPicker prefs={prefs} />
      <Grupo campo="textSize" prefs={prefs} extra={(v) => ({ preview: <TextSizePreview value={v} /> })} />
      <Grupo campo="hourFormat" prefs={prefs} columns={2} extra={(v) => ({ hint: f.hora(v === "12h") })} />
      <Grupo campo="dateFormat" prefs={prefs} extra={(v) => ({ hint: f.fecha(v) })} />
      <p className="num text-xs text-fg-3" aria-live="polite">
        {t("pref.formatSample", { value: f.actual })}
      </p>
    </Modulo>
  );
}
