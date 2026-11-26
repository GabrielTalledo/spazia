// Avatar de la persona (FE-107): iniciales sobre un color estable derivado de su identificador, nunca al azar.
// El hash FNV-1a da el mismo color en cada equipo y sesión; los colores salen de los tokens --avatar-0..9.
import { cn } from "../../lib/cn";

const COLORES = 10;

/** FNV-1a de 32 bits: estable, sin dependencias y bien repartido para cadenas cortas. */
export function stableHash(texto: string): number {
  let h = 0x811c9dc5;
  for (let i = 0; i < texto.length; i++) {
    h ^= texto.charCodeAt(i);
    h = Math.imul(h, 0x01000193);
  }
  return h >>> 0;
}

export const avatarColor = (id: string) => stableHash(id) % COLORES;

/** Dos iniciales del nombre visible (o la primera letra del correo si no hay nombre). */
export function initials(nombre: string): string {
  const partes = nombre
    .trim()
    .split(/[\s@._-]+/)
    .filter(Boolean);
  if (partes.length === 0) return "?";
  const letras = partes.length === 1 ? partes[0].slice(0, 2) : partes[0][0] + partes[partes.length - 1][0];
  return letras.toLocaleUpperCase("es");
}

interface Props {
  id: string;
  name: string;
  size?: "sm" | "md" | "lg";
  className?: string;
}

const TAMANOS = { sm: "size-6 text-xs", md: "size-8 text-sm", lg: "size-12 text-title" } as const;

export function Avatar({ id, name, size = "md", className }: Props) {
  return (
    <span
      aria-hidden="true"
      className={cn(
        "inline-flex shrink-0 items-center justify-center rounded-full font-semibold text-on-accent select-none",
        TAMANOS[size],
        className,
      )}
      style={{ backgroundColor: `var(--avatar-${avatarColor(id)})` }}
    >
      {initials(name)}
    </span>
  );
}
