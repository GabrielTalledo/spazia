// Al cambiar de vista el foco pasa al `h1` (o al contenido si no lo hay): quien usa teclado o lector de pantalla
// oye el título nuevo y no queda sobre el enlace que acaba de usar (WCAG 2.4.3; M6 de la crítica de F3).
import { useEffect } from "react";

const ESPERA_MAX_MS = 2000;

/** Las vistas son diferidas: se observa el contenido hasta que aparezca el `h1`, con un tope para no esperar sin fin. */
export function useFocusHeading(pathname: string): void {
  // La ficha de un dispositivo comparte vista con su lista: solo cuenta la sección, no el parámetro final.
  const seccion = pathname.split("/").slice(0, 3).join("/");
  useEffect(() => {
    const main = document.getElementById("main");
    if (!main) return;
    const llevar = (): boolean => {
      const titulo = main.querySelector<HTMLElement>("h1");
      if (!titulo) return false;
      titulo.tabIndex = -1;
      titulo.focus({ preventScroll: true });
      return true;
    };
    if (llevar()) return;
    const observador = new MutationObserver(() => llevar() && observador.disconnect());
    observador.observe(main, { childList: true, subtree: true });
    const tope = window.setTimeout(() => {
      observador.disconnect();
      main.focus({ preventScroll: true });
    }, ESPERA_MAX_MS);
    return () => {
      observador.disconnect();
      window.clearTimeout(tope);
    };
  }, [seccion]);
}
