// Miniaturas de las preferencias (FE-95, DLT-021): cada una aplica el mismo atributo data-* que <html>,
// así muestran los tokens reales de esa opción. Importadas del MVP (configuracion/AppearanceCard) y rehechas sobre tokens.
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { EXTRA_BACKDROPS, type BackdropId } from "../../theme/prefs";
import "./registerMessages";

const MARCO = "relative flex h-12 overflow-hidden rounded-inner border border-border";

function Barras({ oscuro }: { oscuro: boolean }) {
  const barra = oscuro ? "bg-(--preview-dark-bar)" : "bg-(--preview-light-bar)";
  return (
    <span className="grid content-center gap-1 px-2">
      <span className={cn("h-1.5 w-9 rounded-chip opacity-70", barra)} />
      <span className={cn("h-1.5 w-5 rounded-chip opacity-50", barra)} />
    </span>
  );
}

export function ModePreview({ kind }: { kind: "light" | "dark" | "system" }) {
  const claro = (
    <span className="flex flex-1 bg-(--preview-light-bg)">
      <Barras oscuro={false} />
    </span>
  );
  const oscuro = (
    <span className="flex flex-1 bg-(--preview-dark-bg)">
      <Barras oscuro />
    </span>
  );
  return (
    <span aria-hidden="true" className={MARCO}>
      {kind !== "dark" ? claro : null}
      {kind !== "light" ? oscuro : null}
    </span>
  );
}

export function SwatchPreview({ accent, dark }: { accent: string; dark: boolean }) {
  return (
    <span
      aria-hidden="true"
      className="block h-6 rounded-inner"
      style={{ backgroundColor: `var(--p-accent-${accent}${dark ? "-d" : ""})` }}
    />
  );
}

/** Esquina de una tarjeta con el radio (o la forma de esquina) de la opción. */
export function ShapePreview({ attr, value }: { attr: "radius" | "corner"; value: string }) {
  return (
    <span aria-hidden="true" className={cn(MARCO, "items-end bg-sunken p-2")} {...{ [`data-${attr}`]: value }}>
      <span className="h-8 w-full rounded-card border border-border-strong bg-surface" />
    </span>
  );
}

export function DensityPreview({ value }: { value: string }) {
  return (
    <span
      aria-hidden="true"
      className={cn(MARCO, "flex-col justify-center gap-(--gap) bg-sunken px-2")}
      data-density={value}
    >
      {[0, 1, 2].map((i) => (
        <span key={i} className="h-1 w-full rounded-chip bg-fg-3 opacity-40" />
      ))}
    </span>
  );
}

export function DepthPreview({ value }: { value: string }) {
  return (
    <span aria-hidden="true" className={cn(MARCO, "items-center justify-center bg-bg")} data-depth={value}>
      <span className="h-7 w-14 rounded-inner border border-border bg-surface shadow-card" />
    </span>
  );
}

export function TextSizePreview({ value }: { value: string }) {
  return (
    <span aria-hidden="true" className={cn(MARCO, "items-center justify-center bg-sunken")} data-text={value}>
      <span className="text-base font-semibold text-fg">{t("pref.glyph")}</span>
    </span>
  );
}

export function LayoutPreview({ floating }: { floating: boolean }) {
  return (
    <span aria-hidden="true" className={cn(MARCO, "gap-2 bg-sunken p-1.5")}>
      <span
        className={cn(
          "w-4 shrink-0 border border-border bg-surface",
          floating ? "rounded-inner shadow-card" : "-my-1.5 -ml-1.5 border-y-0 border-l-0",
        )}
      />
      <Barras oscuro={false} />
    </span>
  );
}

export function WidthPreview({ centered }: { centered: boolean }) {
  return (
    <span aria-hidden="true" className={cn(MARCO, "justify-center bg-sunken p-1.5")}>
      <span className={cn("h-full rounded-chip border border-border bg-surface", centered ? "w-1/2" : "w-full")} />
    </span>
  );
}

/** Fondo en miniatura: el degradado sutil o el trazo que declara cada fondo opcional, con el acento elegido. */
export function BackdropPreview({ value }: { value: BackdropId }) {
  const motif = EXTRA_BACKDROPS.find((f) => f.id === value)?.motif;
  return (
    <span aria-hidden="true" className={cn(MARCO, "bg-bg")}>
      {value === "subtle" ? (
        <span className="absolute inset-x-0 top-0 h-full bg-linear-to-b from-accent-soft to-transparent" />
      ) : null}
      {motif ? (
        <svg
          viewBox="0 0 192 48"
          preserveAspectRatio="xMidYMid slice"
          className="absolute inset-0 size-full text-accent opacity-70"
          stroke="currentColor"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <path
            d={motif.d}
            fill={motif.filled ? "currentColor" : "none"}
            fillOpacity={0.18}
            strokeOpacity={0.7}
            vectorEffect="non-scaling-stroke"
          />
          {motif.dots ? <path d={motif.dots} strokeWidth={6} vectorEffect="non-scaling-stroke" /> : null}
        </svg>
      ) : null}
      <span className="absolute bottom-1.5 left-1.5 h-4 w-10 rounded-chip border border-border bg-surface" />
    </span>
  );
}
