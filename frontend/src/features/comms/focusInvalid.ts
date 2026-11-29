// Tras un envío con errores lleva el foco al primer campo inválido del formulario (WCAG 3.3.1, criterio de FE-31).
export function focusFirstInvalid(from: Element | null) {
  const form = from?.closest("form");
  requestAnimationFrame(() => form?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus());
}
