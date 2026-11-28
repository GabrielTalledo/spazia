// Confirmación de las acciones que no se deshacen: retirar, revertir y detener (heurística de prevención de errores).
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";

export function ConfirmDialog({
  open,
  title,
  hint,
  confirm,
  onConfirm,
  onClose,
}: {
  open: boolean;
  title: string;
  hint: string;
  confirm: string;
  onConfirm: () => void;
  onClose: () => void;
}) {
  return (
    <Dialog
      open={open}
      title={title}
      description={hint}
      onClose={onClose}
      footer={
        <>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("models.cancel")}
          </Button>
          <Button
            type="button"
            onClick={() => {
              onClose();
              onConfirm();
            }}
          >
            {confirm}
          </Button>
        </>
      }
    />
  );
}
