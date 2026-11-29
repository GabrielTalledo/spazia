// Confirmación de la aprobación y motivo obligatorio del rechazo de un envío masivo (FE-34).
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { ConfirmDialog } from "./ConfirmDialog";
import { Dialog } from "../identity/Dialog";

export type Asking = "approve" | "reject" | null;

export function DecisionDialogs({
  asking,
  count,
  onClose,
  onDecide,
}: {
  asking: Asking;
  count: number;
  onClose: () => void;
  /** Sin motivo aprueba; con motivo rechaza. */
  onDecide: (reason?: string) => void;
}) {
  const id = useId();
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  return (
    <>
      <ConfirmDialog
        open={asking === "approve"}
        heading={t("appr.confirmTitle", { count })}
        detail={t("appr.confirmHint")}
        back={t("appr.back")}
        action={t("appr.approve")}
        onClose={onClose}
        onConfirm={() => onDecide()}
      />
      <Dialog
        open={asking === "reject"}
        title={t("appr.rejectTitle")}
        description={t("appr.rejectHint")}
        onClose={onClose}
        onSubmit={() => (reason.trim() ? onDecide(reason.trim()) : setMissing(true))}
        footer={
          <>
            <Button type="button" variant="ghost" onClick={onClose}>
              {t("appr.back")}
            </Button>
            <Button type="submit">{t("appr.reject")}</Button>
          </>
        }
      >
        <Field id={`${id}-r`} label={t("appr.rejectReason")} error={missing ? t("appr.rejectError") : undefined}>
          <Textarea
            id={`${id}-r`}
            maxLength={500}
            value={reason}
            aria-invalid={missing}
            aria-describedby={`${id}-r-err`}
            onChange={(e) => {
              setReason(e.target.value);
              setMissing(false);
            }}
          />
        </Field>
      </Dialog>
    </>
  );
}
