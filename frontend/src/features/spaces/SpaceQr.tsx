// Código QR del espacio (FE-41): abre /panel?space=<slug>; sin sesión, el ingreso va primero y no muestra datos del espacio.
// Lo generan operador y administrador. Sin equivalente en el MVP: el diálogo sigue el de SpaceForm (mismo <dialog> y botones).
import { Copy, Download, Printer, QrCode, X } from "lucide-react";
import { useMemo, useRef, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { encodeQr, qrPath } from "./qr";

export function spacePanelUrl(slug: string): string {
  return `${window.location.origin}/panel?space=${encodeURIComponent(slug)}`;
}

export function SpaceQr({ name, slug, compact }: { name: string; slug: string; compact?: boolean }) {
  const dialogo = useRef<HTMLDialogElement>(null);
  const [copiado, setCopiado] = useState(false);
  const url = spacePanelUrl(slug);
  const { d, lado } = useMemo(() => {
    const m = encodeQr(url);
    return { d: qrPath(m), lado: m.length + 8 };
  }, [url]);
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${lado} ${lado}" shape-rendering="crispEdges"><rect width="100%" height="100%" fill="white"/><path d="${d}" fill="black"/></svg>`;

  const descargar = () => {
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([svg], { type: "image/svg+xml" }));
    a.download = `qr-${slug}.svg`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 1000);
  };
  const copiar = async () => {
    await navigator.clipboard?.writeText(url);
    setCopiado(true);
  };

  return (
    <>
      <Button
        variant={compact ? "ghost" : "outline"}
        size={compact ? "icon" : "default"}
        aria-label={compact ? t("spaces.qr.title", { name }) : undefined}
        title={compact ? t("spaces.qr.title", { name }) : undefined}
        onClick={() => {
          setCopiado(false);
          dialogo.current?.showModal();
        }}
      >
        <QrCode size={16} aria-hidden="true" />
        {compact ? null : t("spaces.qr.open")}
      </Button>
      <dialog
        ref={dialogo}
        aria-labelledby={`qr-title-${slug}`}
        className="m-auto w-[min(26rem,calc(100vw-2rem))] rounded-card border border-border bg-surface p-(--pad-card) text-fg shadow-overlay backdrop:bg-black/40 open:motion-fade print:shadow-none"
      >
        <div className="flex items-start justify-between gap-2">
          <h2 id={`qr-title-${slug}`} className="text-base font-semibold">
            {t("spaces.qr.title", { name })}
          </h2>
          <Button
            variant="ghost"
            size="icon"
            aria-label={t("spaces.form.close")}
            onClick={() => dialogo.current?.close()}
          >
            <X size={16} aria-hidden="true" />
          </Button>
        </div>
        <p className="mt-1 text-sm text-fg-2">{t("spaces.qr.hint")}</p>
        <svg
          role="img"
          aria-label={t("spaces.qr.aria", { name })}
          viewBox={`0 0 ${lado} ${lado}`}
          shapeRendering="crispEdges"
          className="mx-auto my-3 size-56 rounded-inner"
        >
          <rect width="100%" height="100%" fill="white" />
          <path d={d} fill="black" />
        </svg>
        <p className="num mb-3 truncate text-center text-xs text-fg-2">{url}</p>
        <div className="flex flex-wrap justify-end gap-2 print:hidden">
          <Button variant="outline" onClick={() => void copiar()}>
            <Copy size={16} aria-hidden="true" />
            {t("spaces.qr.copy")}
          </Button>
          <Button variant="outline" onClick={() => window.print()}>
            <Printer size={16} aria-hidden="true" />
            {t("spaces.qr.print")}
          </Button>
          <Button onClick={descargar}>
            <Download size={16} aria-hidden="true" />
            {t("spaces.qr.download")}
          </Button>
        </div>
        <p role="status" className="mt-2 min-h-5 text-sm text-ok-fg">
          {copiado ? t("spaces.qr.copied") : ""}
        </p>
      </dialog>
    </>
  );
}
