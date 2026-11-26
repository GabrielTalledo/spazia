// Fuentes del cuerpo y de los títulos con vista previa en vivo (FE-95, DLT-021). Importado del MVP (configuracion/FontPicker):
// la fuente se descarga solo al elegirla y se precarga al pasar o enfocar; la muestra usa los mismos atributos data-* que <html>.
import { useId } from "react";
import { t, type Key } from "../../i18n";
import { loadFont } from "../../theme/fonts";
import { OPTIONS, type FontId, type Prefs } from "../../theme/prefs";
import { setPref } from "../../theme/store";
import { OptionGroup } from "./OptionGroup";
import "./registerMessages";

const nombre = (id: FontId) => t(`pref.font.${id}` as Key);

function Muestra({ prefs }: { prefs: Prefs }) {
  const titulo = prefs.fontDisplay === "same" ? prefs.fontBody : prefs.fontDisplay;
  return (
    <div
      aria-live="polite"
      data-font={prefs.fontBody}
      data-font-display={titulo}
      className="grid gap-1 rounded-inner border border-border bg-sunken p-3 font-[family-name:var(--font-body)]"
    >
      <p className="font-display text-title font-semibold text-fg">{t("pref.sampleTitle")}</p>
      <p className="text-sm text-fg-2">{t("pref.sampleBody")}</p>
      <p className="num text-sm text-fg-3">{t("pref.sampleDigits")}</p>
    </div>
  );
}

export function FontPicker({ prefs }: { prefs: Prefs }) {
  const idTitulos = useId();
  return (
    <div className="grid gap-3">
      <Muestra prefs={prefs} />
      <OptionGroup
        label={t("pref.fontBody")}
        description={t("pref.fontBodyHint")}
        value={prefs.fontBody}
        onChange={(valor) => {
          void loadFont(valor);
          setPref("fontBody", valor);
        }}
        onPreview={(valor) => void loadFont(valor)}
        columns={4}
        options={OPTIONS.fontBody.map((id) => ({
          value: id,
          label: nombre(id),
          preview: (
            <span aria-hidden="true" data-font={id} className="font-[family-name:var(--font-body)] text-title text-fg">
              {t("pref.glyph")}
            </span>
          ),
        }))}
      />
      <div className="grid gap-1">
        <label htmlFor={idTitulos} className="text-sm font-semibold text-fg">
          {t("pref.fontDisplay")}
        </label>
        <select
          id={idTitulos}
          value={prefs.fontDisplay}
          onChange={(e) => {
            const valor = e.target.value as Prefs["fontDisplay"];
            if (valor !== "same") void loadFont(valor);
            setPref("fontDisplay", valor);
          }}
          className="h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg hover:border-fg-3"
        >
          {OPTIONS.fontDisplay.map((id) => (
            <option key={id} value={id}>
              {id === "same" ? t("pref.fontSame") : nombre(id)}
            </option>
          ))}
        </select>
        <p className="text-xs text-fg-3">{t("pref.fontDisplayHint")}</p>
      </div>
    </div>
  );
}
