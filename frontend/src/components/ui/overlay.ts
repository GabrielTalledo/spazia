// Clases compartidas por las capas flotantes importadas del MVP (diálogo, hoja, menú, selector, ventana emergente, ayuda):
// superficie, velo y entrada breve solo con opacity y transform; las duraciones salen de los tokens y valen 0 con movimiento reducido.
export const SCRIM =
  "fixed inset-0 z-50 bg-scrim transition-opacity duration-(--dur-base) ease-spazia starting:opacity-0 motion-reduce:transition-none";

export const FLOATING = "rounded-overlay border border-border bg-raised text-fg shadow-overlay";

/** Entrada de las capas pequeñas: aparece y crece desde su origen (Radix fija el origen de la transformación). */
export const POP_IN =
  "transition-[opacity,scale] duration-(--dur-fast) ease-spazia starting:scale-95 starting:opacity-0 motion-reduce:transition-none";

/** Entrada de los diálogos centrados: igual que `POP_IN` con la duración base. */
export const DIALOG_IN =
  "transition-[opacity,scale] duration-(--dur-base) ease-spazia starting:scale-95 starting:opacity-0 motion-reduce:transition-none";

/** Elemento de lista dentro de un menú o selector: resaltado visible por teclado y puntero. */
export const MENU_ITEM =
  "relative flex min-h-(--row-h) cursor-default items-center gap-2 rounded-inner px-2 text-sm text-fg outline-none select-none data-[disabled]:pointer-events-none data-[disabled]:opacity-50 data-[highlighted]:bg-hover [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4";

/** Botón de cerrar de diálogos y hojas: área de 28 px (WCAG 2.5.8 pide 24 px como mínimo). */
export const CLOSE_BUTTON =
  "absolute top-3 right-3 inline-flex size-7 items-center justify-center rounded-control text-fg-2 transition-colors duration-(--dur-fast) hover:bg-hover hover:text-fg disabled:pointer-events-none";

/** Campo de formulario: mismo alto, borde y estados que `Field` (foco con el anillo global, error con `aria-invalid`). */
export const CONTROL =
  "rounded-control border border-border-strong bg-surface text-base text-fg transition-colors duration-(--dur-fast) hover:border-fg-3 disabled:cursor-not-allowed disabled:opacity-50 aria-invalid:border-critical";
