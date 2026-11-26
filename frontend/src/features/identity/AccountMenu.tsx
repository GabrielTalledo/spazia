// Menú de la cuenta en la cabecera (FE-107, SD-10): avatar con color estable, nombre, rol y accesos al perfil y al cierre.
// Patrón de botón de menú de la APG; la lista se descarga al abrirla (AccountMenuList) y el foco vuelve al botón al cerrar.
import { lazy, Suspense, useCallback, useId, useRef, useState } from "react";
import { registerMessages, t } from "../../i18n";
import { Avatar } from "./Avatar";
import { accountMenuMessages } from "./accountMenuMessages";

registerMessages(accountMenuMessages);

const AccountMenuList = lazy(() => import("./AccountMenuList"));

interface Props {
  id: string;
  name: string;
  roleLabel: string;
}

export function AccountMenu({ id, name, roleLabel }: Props) {
  const [abierto, setAbierto] = useState(false);
  const base = useId();
  const boton = useRef<HTMLButtonElement>(null);
  const cerrar = useCallback((devolverFoco: boolean) => {
    setAbierto(false);
    if (devolverFoco) boton.current?.focus();
  }, []);

  return (
    <div className="relative">
      <button
        ref={boton}
        type="button"
        aria-haspopup="menu"
        aria-expanded={abierto}
        aria-controls={abierto ? `${base}-menu` : undefined}
        onClick={() => setAbierto((v) => !v)}
        onKeyDown={(e) => {
          if (e.key === "ArrowDown") {
            e.preventDefault();
            setAbierto(true);
          }
        }}
        className="flex min-w-0 items-center gap-2 rounded-control px-1 py-0.5 hover:bg-hover focus-visible:ring-2 focus-visible:ring-focus focus-visible:outline-none aria-expanded:bg-hover"
      >
        <span className="sr-only">{t("account.menu")}</span>
        <span className="flex min-w-0 flex-col items-end leading-tight max-sm:sr-only">
          <span className="max-w-32 truncate text-sm font-medium text-fg">{name}</span>
          <span className="text-xs text-fg-3">{roleLabel}</span>
        </span>
        <Avatar id={id} name={name} size="md" />
      </button>
      {abierto ? (
        <Suspense fallback={null}>
          <AccountMenuList id={`${base}-menu`} name={name} roleLabel={roleLabel} trigger={boton} onClose={cerrar} />
        </Suspense>
      ) : null}
    </div>
  );
}
