// Confirmación compartida de lo que no se deshace (aprobar, publicar, cerrar, retirar, desvincular) sobre el diálogo
// nativo de las demás vistas: cumple la política de estilos, atrapa el foco y lo devuelve a quien lo abrió.
import { Button } from "../../components/ui/Button";
import { Dialog } from "../identity/Dialog";

interface Props {
  open: boolean;
  /** Textos ya traducidos con el catálogo. */
  heading: string;
  detail: string;
  back: string;
  action: string;
  onClose: () => void;
  onConfirm: () => void;
}

export function ConfirmDialog({ open, heading, detail, back, action, onClose, onConfirm }: Props) {
  return (
    <Dialog
      open={open}
      title={heading}
      description={detail}
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            {back}
          </Button>
          <Button
            onClick={() => {
              onConfirm();
              onClose();
            }}
          >
            {action}
          </Button>
        </>
      }
    />
  );
}
