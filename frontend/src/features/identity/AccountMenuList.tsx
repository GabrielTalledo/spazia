// Lista desplegable del menú de la cuenta: se descarga al abrirlo por primera vez (presupuesto del paquete inicial).
// Flechas, Inicio y Fin mueven el foco; Escape cierra y lo devuelve al botón; un clic fuera también cierra.
import { LogOut, ShieldCheck, UserRound } from "lucide-react";
import { useEffect, useRef, type KeyboardEvent, type RefObject } from "react";
import { Link } from "react-router";
import { t } from "../../i18n";

interface Props {
  id: string;
  name: string;
  roleLabel: string;
  trigger: RefObject<HTMLButtonElement | null>;
  onClose: (returnFocus: boolean) => void;
}

const ITEM =
  "flex h-(--control-h) w-full items-center gap-2 rounded-inner px-2 text-left text-sm text-fg outline-none hover:bg-hover focus-visible:bg-hover focus-visible:ring-2 focus-visible:ring-focus";

export default function AccountMenuList({ id, name, roleLabel, trigger, onClose }: Props) {
  const menu = useRef<HTMLDivElement>(null);
  const items = () => [...(menu.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? [])];

  useEffect(() => {
    items()[0]?.focus();
    const fuera = (e: PointerEvent) => {
      const nodo = e.target as Node;
      if (!menu.current?.contains(nodo) && !trigger.current?.contains(nodo)) onClose(false);
    };
    document.addEventListener("pointerdown", fuera);
    return () => document.removeEventListener("pointerdown", fuera);
  }, [onClose, trigger]);

  const teclas = (e: KeyboardEvent) => {
    const lista = items();
    const i = lista.indexOf(document.activeElement as HTMLElement);
    const destino = { ArrowDown: i + 1, ArrowUp: i - 1, Home: 0, End: lista.length - 1 }[e.key];
    if (e.key === "Escape") return onClose(true);
    if (e.key === "Tab") return onClose(false);
    if (destino === undefined) return;
    e.preventDefault();
    lista[(destino + lista.length) % lista.length]?.focus();
  };
  const salir = async () => {
    await import("./api").then(({ logout }) => logout()).catch(() => undefined);
    window.location.assign("/login");
  };

  return (
    <div
      ref={menu}
      id={id}
      role="menu"
      aria-label={t("account.menu")}
      onKeyDown={teclas}
      className="motion-fade absolute top-full right-0 z-30 mt-1 grid w-56 origin-top-right gap-0.5 rounded-overlay border border-border bg-raised p-1 shadow-overlay starting:scale-95 starting:opacity-0"
    >
      <div className="grid border-b border-border px-2 pt-1 pb-2 sm:hidden">
        <span className="truncate text-sm font-medium text-fg">{name}</span>
        <span className="text-xs text-fg-3">{roleLabel}</span>
      </div>
      <Link role="menuitem" tabIndex={-1} to="/profile" onClick={() => onClose(false)} className={ITEM}>
        <UserRound size={16} aria-hidden="true" className="text-fg-2" />
        {t("account.profile")}
      </Link>
      <Link role="menuitem" tabIndex={-1} to="/privacy" onClick={() => onClose(false)} className={ITEM}>
        <ShieldCheck size={16} aria-hidden="true" className="text-fg-2" />
        {t("account.privacy")}
      </Link>
      <button role="menuitem" tabIndex={-1} type="button" onClick={() => void salir()} className={ITEM}>
        <LogOut size={16} aria-hidden="true" className="text-fg-2" />
        {t("account.logout")}
      </button>
    </div>
  );
}
