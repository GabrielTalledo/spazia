// Marco de las páginas públicas del ingreso (FE-107): marca y tarjeta centrada, sin barra lateral ni cabecera.
// Adaptado del MVP (cuenta/AuthLayout): tokens de Spazia, catálogo único y sin avisos de modo de desarrollo.
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import "./registerMessages";

interface Props {
  title: string;
  description?: ReactNode;
  icon?: LucideIcon;
  /** Tono del icono: neutro, de espera o de rechazo; los colores de estado salen de los tokens. */
  tone?: "accent" | "warn" | "critical";
  children?: ReactNode;
  footer?: ReactNode;
}

const TONOS = {
  accent: "bg-accent-soft text-accent",
  warn: "bg-warn-bg text-warn-fg",
  critical: "bg-critical-bg text-critical-fg",
} as const;

export function AuthLayout({ title, description, icon: Icono, tone = "accent", children, footer }: Props) {
  return (
    <main className="flex min-h-dvh flex-col items-center justify-center gap-4 bg-bg px-(--gap) py-8">
      <p className="flex items-center gap-2 font-display text-title font-semibold text-fg">
        <span aria-hidden="true" className="inline-block size-3 rounded-chip bg-accent" />
        {t("app.name")}
      </p>
      <section
        aria-labelledby="auth-title"
        className="motion-fade grid w-full max-w-md gap-4 rounded-card border border-border bg-surface p-6 shadow-card starting:translate-y-1 starting:opacity-0"
      >
        <div className="grid gap-2">
          {Icono ? (
            <span className={cn("inline-flex size-9 items-center justify-center rounded-control", TONOS[tone])}>
              <Icono size={18} aria-hidden="true" />
            </span>
          ) : null}
          <h1 id="auth-title" className="text-title font-semibold text-fg">
            {title}
          </h1>
          {description ? <div className="text-sm text-fg-2">{description}</div> : null}
        </div>
        {children}
      </section>
      {footer ? <div className="max-w-md text-center text-sm text-fg-3">{footer}</div> : null}
      <p className="max-w-md text-center text-xs text-fg-3">{t("login.privacy")}</p>
    </main>
  );
}
