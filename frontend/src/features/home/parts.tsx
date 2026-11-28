// Piezas del inicio: enlace de módulo, filas en carga y aviso de error con reintento (FE-99).
import { ArrowUpRight } from "lucide-react";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";

export const ModuleLink = ({ to, children }: { to: string; children: ReactNode }) => (
  <Link
    to={to}
    className="inline-flex shrink-0 items-center gap-1 rounded-control text-sm font-medium text-accent underline-offset-4 hover:underline"
  >
    {children}
    <ArrowUpRight size={14} aria-hidden="true" />
  </Link>
);

export const Loading = () => (
  <div aria-hidden="true" className="grid gap-1">
    <Skeleton className="h-10" />
    <Skeleton className="h-10" />
  </div>
);

export function Failed({ text, onRetry }: { text: string; onRetry: () => void }) {
  return (
    <div role="alert" className="flex flex-wrap items-center justify-between gap-2">
      <p className="text-sm text-fg">{text}</p>
      <Button variant="outline" onClick={onRetry}>
        {t("state.retry")}
      </Button>
    </div>
  );
}

export const Empty = ({ title, hint }: { title: string; hint: string }) => (
  <div>
    <p className="text-sm font-medium text-fg">{title}</p>
    <p className="text-xs text-fg-2">{hint}</p>
  </div>
);
