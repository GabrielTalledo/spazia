// Selector de espacio de la cabecera (IUI-F0-07, SPEC-004 §2.9): cambia solo el parámetro `space`; ofrece únicamente los espacios del actor.
import { useSearchParams } from "react-router";
import { t } from "../i18n";
import { SPACE_PARAM, useSpaces } from "./useSpaces";

export function SpaceSelect() {
  const { espacios } = useSpaces();
  const [params, setParams] = useSearchParams();
  if (espacios.length === 0) return null;
  const actual = params.get(SPACE_PARAM) ?? espacios[0].slug;
  const conocido = espacios.some((e) => e.slug === actual);
  return (
    <label className="flex min-w-0 items-center gap-2 text-sm text-fg-2">
      <span className="max-md:sr-only">{t("shell.space")}</span>
      <select
        value={conocido ? actual : ""}
        onChange={(evento) => {
          const siguiente = new URLSearchParams(params);
          siguiente.set(SPACE_PARAM, evento.target.value);
          setParams(siguiente);
        }}
        className="h-(--control-h) max-w-40 min-w-0 truncate rounded-control border border-border-strong bg-surface px-2 text-base text-fg hover:bg-hover md:max-w-64"
      >
        {conocido ? null : <option value="" disabled />}
        {espacios.map((e) => (
          <option key={e.space_id} value={e.slug}>
            {e.name}
          </option>
        ))}
      </select>
    </label>
  );
}
