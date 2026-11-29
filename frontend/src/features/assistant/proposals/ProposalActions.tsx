// «Confirmar» y «Descartar» sin foco previo; lo que afecta a terceros (cancelar reservas ajenas, cierres) pide un
// segundo paso en un diálogo cuyo foco inicial está en «Volver» (FE-204, FE-205, DLT-047).
import { Check, X } from "lucide-react";
import { useRef, useState } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../../../components/ui/AlertDialog";
import { Button } from "../../../components/ui/Button";
import { t } from "../../../i18n";
import type { ProposedAction } from "./api";
import { ProposalDetails } from "./ProposalDetails";

interface Props {
  action: ProposedAction;
  busy: boolean;
  onConfirm: () => void;
  onReject: () => void;
}

export function ProposalActions({ action, busy, onConfirm, onReject }: Props) {
  const [asking, setAsking] = useState(false);
  const { verb, second_step: second } = action.summary;
  const trigger = useRef<HTMLButtonElement>(null);
  return (
    <div className="flex flex-wrap items-center gap-2">
      <Button ref={trigger} disabled={busy} onClick={second ? () => setAsking(true) : onConfirm}>
        <Check size={14} aria-hidden="true" />
        {t("assistant.action.confirm")}
      </Button>
      <Button variant="outline" disabled={busy} onClick={onReject}>
        <X size={14} aria-hidden="true" />
        {t("assistant.action.reject")}
      </Button>
      {second ? (
        <AlertDialog open={asking} onOpenChange={setAsking}>
          {/* Se abre sin disparador de Radix: el foco vuelve a «Confirmar» a mano. */}
          <AlertDialogContent
            onCloseAutoFocus={(e) => {
              e.preventDefault();
              trigger.current?.focus();
            }}
          >
            <AlertDialogHeader>
              <AlertDialogTitle>{t("assistant.action.secondTitle", { verb })}</AlertDialogTitle>
              <AlertDialogDescription>{t("assistant.action.secondHint")}</AlertDialogDescription>
            </AlertDialogHeader>
            <ProposalDetails action={action} />
            <AlertDialogFooter>
              <AlertDialogCancel>{t("assistant.action.secondCancel")}</AlertDialogCancel>
              <AlertDialogAction onClick={onConfirm}>{t("assistant.action.secondOk")}</AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      ) : null}
    </div>
  );
}
