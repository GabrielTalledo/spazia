// Selector de espacio de la cabecera (IUI-F0-07, SPEC-004 §2.9, FE-98): cambia solo el parámetro `space`; ofrece únicamente
// los espacios del actor y, con dos o más, «Todos» (`space=all`) para ver sus condiciones juntas. Selector nativo con tokens (IUI-F1-17), sin icono extra para cuidar el paquete inicial.
import { useSearchParams } from "react-router";
import { spacesShellMessages } from "../features/spaces/shellMessages";
import { registerMessages, t } from "../i18n";
import { ALL_SPACES, SPACE_PARAM, useSpaces } from "./useSpaces";

registerMessages(spacesShellMessages);

export function SpaceSelect() {
  const { espacios } = useSpaces();
  const [params, setParams] = useSearchParams();
  if (espacios.length === 0) return null;
  const actual = params.get(SPACE_PARAM) ?? espacios[0].slug;
  const multi = espacios.length > 1;
  const conocido = (multi && actual === ALL_SPACES) || espacios.some((e) => e.slug === actual);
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
        className="h-(--control-h) max-w-40 min-w-0 truncate rounded-control border border-border-strong bg-surface px-2 text-base text-fg transition-colors duration-(--dur-fast) outline-none hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) motion-reduce:transition-none md:max-w-64"
      >
        {conocido ? null : <option value="" disabled />}
        {multi ? <option value={ALL_SPACES}>{t("spaces.all")}</option> : null}
        {espacios.map((e) => (
          <option key={e.space_id} value={e.slug}>
            {e.name}
          </option>
        ))}
      </select>
    </label>
  );
}
