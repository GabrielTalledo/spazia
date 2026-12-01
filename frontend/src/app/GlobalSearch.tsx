// Botón «Buscar» de la cabecera y atajo Ctrl+K / Cmd+K. La paleta y sus consultas se descargan y piden solo al abrirla
// (presupuesto del paquete, SPEC-004 §2.12).
import { Search } from "lucide-react";
import { lazy, Suspense, useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router";
import { Button } from "../components/ui/Button";
import type { SearchResult } from "../features/search/model";
import { t } from "../i18n";

const SearchPalette = lazy(() => import("../features/search/SearchPalette"));

/** Campo donde se escribe: allí el atajo se deja al navegador o al editor (lección del MVP). */
function isEditable(element: Element | null): boolean {
  if (!(element instanceof HTMLElement)) return false;
  return element.isContentEditable || element.matches("textarea, select, input:not([type=checkbox], [type=radio])");
}

export function GlobalSearch() {
  const [open, setOpen] = useState(false);
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const button = useRef<HTMLButtonElement>(null);
  const origin = useRef<Element | null>(null);
  /** Destino elegido: al cerrar, el foco va al contenido y no vuelve al origen. */
  const target = useRef<string | null>(null);

  const show = () => {
    origin.current = document.activeElement;
    target.current = null;
    setOpen(true);
  };

  useEffect(() => {
    const keyDown = (event: KeyboardEvent) => {
      if (!(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey) return;
      if (event.key.toLowerCase() !== "k" || (!open && isEditable(document.activeElement))) return;
      event.preventDefault();
      if (open) setOpen(false);
      else show();
    };
    window.addEventListener("keydown", keyDown);
    return () => window.removeEventListener("keydown", keyDown);
  });

  const restoreFocus = (event: Event) => {
    event.preventDefault();
    // Al cambiar de vista el foco lo pone su título (useFocusHeading).
    if (target.current !== null) {
      if (target.current === pathname) document.getElementById("main")?.focus();
      return;
    }
    const previous = origin.current;
    if (previous instanceof HTMLElement && previous !== document.body && previous.isConnected) previous.focus();
    else button.current?.focus();
  };

  const choose = (result: SearchResult) => {
    target.current = result.to.split("?")[0] ?? result.to;
    setOpen(false);
    void navigate(result.to, { state: result.state });
  };

  return (
    <>
      <Button
        ref={button}
        variant="outline"
        onClick={show}
        aria-haspopup="dialog"
        aria-keyshortcuts="Control+K Meta+K"
        className="max-sm:px-2"
      >
        <Search size={16} aria-hidden="true" />
        <span className="max-sm:sr-only">{t("shell.search")}</span>
        <kbd aria-hidden="true" className="num text-xs font-normal text-fg-3 max-md:hidden">
          {t("shell.searchShortcut")}
        </kbd>
      </Button>
      {open ? (
        <Suspense fallback={null}>
          <SearchPalette onClose={() => setOpen(false)} onSelect={choose} onCloseAutoFocus={restoreFocus} />
        </Suspense>
      ) : null}
    </>
  );
}
