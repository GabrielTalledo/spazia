// Carga y fallo del inventario de activos (FE-26).
import { TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";

export function Loading() {
  return (
    <div aria-hidden="true" className="grid gap-2">
      <Skeleton className="h-10" />
      <Skeleton className="h-10" />
      <Skeleton className="h-10" />
    </div>
  );
}

export function Failed({ onRetry }: { onRetry: () => void }) {
  return (
    <EmptyState
      icon={TriangleAlert}
      title={t("assets.error.title")}
      action={
        <Button variant="outline" onClick={onRetry}>
          {t("state.retry")}
        </Button>
      }
    />
  );
}
