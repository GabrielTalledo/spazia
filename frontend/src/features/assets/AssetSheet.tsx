// Ficha de un activo en hoja lateral (`?asset=`) en pantallas angostas (FE-26, SPEC-030 R2). Base: `DetailSheet` del
// prototipo (apertura por parámetro y foco devuelto).
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { t } from "../../i18n";
import { AssetRecord, type RecordProps } from "./AssetRecord";
import { useAsset } from "./hooks";
import { focusOpener } from "./useReturnFocus";

export function AssetSheet({ spaceName, onClose, ...props }: RecordProps & { spaceName: string; onClose: () => void }) {
  const query = useAsset(props.spaceId, props.assetId);
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()}>
      <SheetContent
        className="w-[min(96vw,32rem)]"
        onCloseAutoFocus={(e) => {
          e.preventDefault();
          setTimeout(() => focusOpener(props.assetId));
        }}
      >
        <SheetHeader>
          <SheetTitle className="break-words">{query.data?.name ?? t("assets.title")}</SheetTitle>
          <SheetDescription>{t("assets.sheet.description", { space: spaceName })}</SheetDescription>
        </SheetHeader>
        <AssetRecord {...props} query={query} />
      </SheetContent>
    </Sheet>
  );
}
