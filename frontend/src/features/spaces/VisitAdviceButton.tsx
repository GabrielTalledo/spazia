// «¿Conviene ir ahora?» (CAMBIO-019): pide el consejo del espacio y lo anuncia; indica si lo redactó la IA.
import { useMutation } from "@tanstack/react-query";
import { Sparkles } from "lucide-react";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { askVisitAdvice } from "./weatherApi";

export function VisitAdviceButton({ spaceId }: { spaceId: string }) {
  const consejo = useMutation({ mutationFn: () => askVisitAdvice(spaceId) });
  const ocupado = consejo.error instanceof ApiError && consejo.error.status === 429;
  return (
    <div className="flex flex-col gap-2">
      <Button className="w-fit" disabled={consejo.isPending} onClick={() => consejo.mutate()}>
        <Sparkles size={16} aria-hidden="true" />
        {t("visit.ask")}
      </Button>
      <div aria-live="polite" className="flex flex-col gap-1">
        {consejo.isPending ? <p className="text-sm text-fg-2">{t("visit.loading")}</p> : null}
        {consejo.isError ? (
          <p className="text-sm text-critical-fg">{t(ocupado ? "visit.busy" : "visit.error")}</p>
        ) : null}
        {consejo.data && !consejo.isPending ? (
          <div className="flex flex-col gap-1 rounded-card bg-accent-soft px-3 py-2">
            <p className="text-sm text-fg">{consejo.data.answer}</p>
            <p className="text-xs text-fg-2">{t(consejo.data.source === "ai" ? "visit.byAi" : "visit.byRules")}</p>
          </div>
        ) : null}
      </div>
    </div>
  );
}
