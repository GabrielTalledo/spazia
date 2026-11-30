// Ficha del activo en el panel lateral desde `xl`: sin velo y junto a la tabla; toma el foco solo si la persona la
// pidió (FE-26, SPEC-030 R2). Base: `DetailSheet` del prototipo, recreada como panel fijo (DLT-029).
import { X } from "lucide-react";
import { useEffect, useId, useRef } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { AssetRecord, type RecordProps } from "./AssetRecord";
import { useAsset } from "./hooks";

interface Props extends RecordProps {
  spaceName: string;
  /** Cambia cada vez que la persona pide ver este activo; `null` si se muestra por omisión o por enlace. */
  focus: object | null;
  onClose: () => void;
}

export function AssetPanel({ spaceName, focus, onClose, ...props }: Props) {
  const query = useAsset(props.spaceId, props.assetId);
  const title = useRef<HTMLHeadingElement>(null);
  const id = useId();
  useEffect(() => {
    if (focus) title.current?.focus();
  }, [focus]);
  return (
    <section aria-labelledby={id} className="min-w-0 rounded-card border border-border bg-surface shadow-card">
      <div className="flex items-start justify-between gap-2 px-(--pad-card) pt-(--pad-card)">
        <div className="grid min-w-0 gap-0.5">
          <h2
            id={id}
            ref={title}
            tabIndex={-1}
            className="rounded-control text-base font-semibold break-words text-fg outline-none focus-visible:ring-2 focus-visible:ring-(--ring)"
          >
            {query.data?.name ?? t("assets.title")}
          </h2>
          <p className="text-xs text-fg-2">{t("assets.sheet.description", { space: spaceName })}</p>
        </div>
        <Button variant="ghost" aria-label={t("assets.panel.close")} onClick={onClose}>
          <X size={16} aria-hidden="true" />
        </Button>
      </div>
      <AssetRecord key={props.assetId} {...props} query={query} />
    </section>
  );
}
