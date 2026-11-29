// Sustituye a `react-style-singleton` (alias en vite.config.ts): los diálogos y hojas de Radix bloquean el desplazamiento
// con un <style> en línea que la CSP `style-src 'self'` rechaza. Una hoja construida (CSSOM) aplica el mismo CSS sin
// relajar la política (SPEC-003 R35, RNF-18).
import { useEffect } from "react";

const supported = () => "adoptedStyleSheets" in document && "replaceSync" in CSSStyleSheet.prototype;

/** Hoja compartida: entra con el primer uso y sale con el último, como la original. */
export function stylesheetSingleton() {
  let users = 0;
  let sheet: CSSStyleSheet | null = null;
  return {
    add(css: string) {
      if (users === 0 && supported()) {
        sheet = new CSSStyleSheet();
        sheet.replaceSync(css);
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
      }
      users++;
    },
    remove() {
      users--;
      if (users > 0 || !sheet) return;
      document.adoptedStyleSheets = document.adoptedStyleSheets.filter((s) => s !== sheet);
      sheet = null;
    },
  };
}

export function styleHookSingleton() {
  const sheet = stylesheetSingleton();
  return function useStyle(styles: string, isDynamic?: boolean) {
    // Mismo contrato que la librería: los estilos solo se renuevan si son dinámicos.
    const key = isDynamic ? styles : "";
    useEffect(() => {
      sheet.add(styles);
      return () => sheet.remove();
      // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [key]);
  };
}

export function styleSingleton() {
  const useStyle = styleHookSingleton();
  return function Sheet({ styles, dynamic }: { styles: string; dynamic?: boolean }) {
    useStyle(styles, dynamic);
    return null;
  };
}
