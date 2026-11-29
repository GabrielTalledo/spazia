// Botón «Ver más» de las listas paginadas; no aparece cuando ya se mostró todo (FE-31, FE-34, FE-38).
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";

export function MoreButton({ more, busy, onClick }: { more: boolean; busy: boolean; onClick: () => void }) {
  return more ? (
    <Button variant="outline" className="self-center" disabled={busy} onClick={onClick}>
      {t("news.more")}
    </Button>
  ) : null;
}
