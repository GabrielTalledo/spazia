// Falla común de los módulos de Análisis, con reintento: nunca se muestra como «sin datos» (FE-77, INV-03).
import { RotateCcw } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { ModuleNote } from "../../routes/panel/Module";

export function Failed({ onRetry }: { onRetry: () => void }) {
  return (
    <div role="alert">
      <ModuleNote
        title={t("analysis.error.title")}
        hint={t("state.errorHint")}
        action={
          <Button variant="outline" onClick={onRetry}>
            <RotateCcw size={14} aria-hidden="true" />
            {t("state.retry")}
          </Button>
        }
      />
    </div>
  );
}
