// Avisos fijos del asistente (SPEC-019 R9, R15): rótulo de contenido generado, proveedor fuera del país y estado sin
// IA o con tope alcanzado, con el motivo en lenguaje claro.
import { CircleOff, Globe, Sparkles } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import type { Mode } from "./quota";
import { formatWhen } from "./quota";

export function Disclosure() {
  return (
    <div className="grid gap-1 rounded-card border border-border bg-sunken p-2.5 text-xs text-fg-2">
      <p className="flex flex-wrap items-center gap-2">
        <Badge tone="accent" dot={false}>
          <Sparkles size={12} aria-hidden="true" />
          {t("assistant.generated")}
        </Badge>
        <span>{t("assistant.generatedHint")}</span>
      </p>
      <p className="flex items-start gap-2">
        <Globe size={14} aria-hidden="true" className="mt-px shrink-0 text-fg-3" />
        <span>
          {t("assistant.provider")} {t("assistant.retention")}
        </span>
      </p>
    </div>
  );
}

export function ModeBanner({ mode, resetsAt }: { mode: Mode; resetsAt: string }) {
  return (
    <div role="status" className="motion-fade flex items-start gap-2 rounded-card border border-warn bg-warn-bg p-2.5">
      <CircleOff size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-warn-fg" />
      <div className="grid gap-0.5">
        <h2 className="text-base font-semibold text-fg">
          {t(mode.capped ? "assistant.mode.blockedTitle" : "assistant.mode.title")}
        </h2>
        {mode.reason ? <p className="text-sm text-fg">{t(mode.reason, { when: formatWhen(resetsAt) })}</p> : null}
        <p className="text-sm text-fg-2">{t("assistant.mode.guided")}</p>
      </div>
    </div>
  );
}
