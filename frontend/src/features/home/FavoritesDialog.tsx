// Elección y orden de los favoritos (FE-99): hasta 6, con botones de teclado para subir, bajar y quitar.
import { ArrowDown, ArrowUp, X } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { MAX_FAVORITES, useSaveFavorites } from "./api";
import { move } from "./model";

interface Item {
  space_id: string;
  name: string;
}

export function FavoritesDialog({
  current,
  spaces,
  onClose,
  onSaved,
}: {
  current: Item[];
  spaces: Item[];
  onClose: () => void;
  onSaved: () => void;
}) {
  const id = useId();
  const [elegidos, setElegidos] = useState(current);
  const guardar = useSaveFavorites();
  const libres = spaces.filter((e) => !elegidos.some((x) => x.space_id === e.space_id));
  const lleno = elegidos.length >= MAX_FAVORITES;
  const accion = (etiqueta: string, icono: typeof X, onClick: () => void, disabled = false) => {
    const Icono = icono;
    return (
      <Button type="button" variant="ghost" size="icon" aria-label={etiqueta} disabled={disabled} onClick={onClick}>
        <Icono size={14} aria-hidden="true" />
      </Button>
    );
  };

  return (
    <Dialog
      open
      size="md"
      title={t("home.edit.title")}
      description={t("home.edit.hint")}
      onClose={onClose}
      onSubmit={() =>
        guardar.mutate(
          elegidos.map((e) => e.space_id),
          { onSuccess: onSaved },
        )
      }
      footer={
        <>
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("home.edit.cancel")}
          </Button>
          <Button type="submit" disabled={guardar.isPending}>
            {t("home.edit.save")}
          </Button>
        </>
      }
    >
      <p aria-live="polite" className="num text-xs text-fg-2">
        {t("home.edit.chosen", { n: elegidos.length })}
      </p>
      <ol className="grid gap-1">
        {elegidos.map((e, i) => (
          <li key={e.space_id} className="flex items-center gap-1 rounded-control bg-sunken py-0.5 pr-0.5 pl-2">
            <span className="min-w-0 flex-1 truncate text-sm text-fg">{e.name}</span>
            {accion(t("home.edit.up", { name: e.name }), ArrowUp, () => setElegidos(move(elegidos, i, -1)), i === 0)}
            {accion(
              t("home.edit.down", { name: e.name }),
              ArrowDown,
              () => setElegidos(move(elegidos, i, 1)),
              i === elegidos.length - 1,
            )}
            {accion(t("home.edit.remove", { name: e.name }), X, () => setElegidos(elegidos.filter((x) => x !== e)))}
          </li>
        ))}
      </ol>
      <Field id={id} label={t("home.edit.add")} hint={lleno ? t("home.edit.full") : undefined}>
        <NativeSelect
          id={id}
          value=""
          disabled={lleno || libres.length === 0}
          onChange={(ev) => {
            const nuevo = libres.find((e) => e.space_id === ev.target.value);
            if (nuevo) setElegidos([...elegidos, { space_id: nuevo.space_id, name: nuevo.name }]);
          }}
        >
          <option value="">{t("home.edit.choose")}</option>
          {libres.map((e) => (
            <option key={e.space_id} value={e.space_id}>
              {e.name}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Toast text={guardar.isError ? t("home.edit.failed") : null} error />
    </Dialog>
  );
}
