// Revalidación del segundo factor (D-09, ventana de 10 min): una acción sensible que responde «totp_required»
// abre este diálogo, valida el código y se reintenta sola; cancelar la deja sin hacer.
import { ShieldCheck } from "lucide-react";
import { useCallback, useRef, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { verifyTotp } from "./api";
import { CodeField, isCompleteCode } from "./CodeField";
import { Dialog } from "./Dialog";
import { needsTotp, problemCode, problemStatus } from "./http";
import "./registerMessages";

/** Mensaje del catálogo para un fallo al validar el código; nunca el detalle crudo del servidor. */
export function totpErrorText(e: unknown): string {
  const codigo = problemCode(e);
  if (codigo === "totp_locked" || problemStatus(e) === 429) return t("totp.locked");
  if (codigo === "totp_invalid") return t("totp.invalid");
  if (codigo === "totp_not_enrolled") return t("totp.notEnrolled");
  return t("totp.failed");
}

export class TotpCancelled extends Error {
  constructor() {
    super("totp_cancelled");
  }
}

interface Props {
  open: boolean;
  onVerified: () => void;
  onCancel: () => void;
}

export function TotpDialog({ open, onVerified, onCancel }: Props) {
  const [codigo, setCodigo] = useState("");
  const [error, setError] = useState<string>();
  const [enviando, setEnviando] = useState(false);
  const cerrar = () => {
    setCodigo("");
    setError(undefined);
    onCancel();
  };
  const validar = async () => {
    if (!isCompleteCode(codigo)) return setError(t("totp.incomplete"));
    setEnviando(true);
    try {
      await verifyTotp(codigo);
      setCodigo("");
      setError(undefined);
      onVerified();
    } catch (e) {
      setError(totpErrorText(e));
    } finally {
      setEnviando(false);
    }
  };
  return (
    <Dialog
      open={open}
      title={t("totp.revalidateTitle")}
      description={t("totp.revalidateHint")}
      onClose={cerrar}
      onSubmit={() => void validar()}
      footer={
        <>
          <Button type="button" variant="outline" onClick={cerrar}>
            {t("identity.cancel")}
          </Button>
          <Button type="submit" disabled={enviando}>
            <ShieldCheck size={16} aria-hidden="true" />
            {enviando ? t("totp.verifying") : t("totp.confirm")}
          </Button>
        </>
      }
    >
      <CodeField value={codigo} onChange={setCodigo} error={error} autoFocus disabled={enviando} />
    </Dialog>
  );
}

type Espera = { resolve: () => void; reject: (e: unknown) => void };

/**
 * Envuelve las acciones sensibles: `run` reintenta tras validar el código; `confirm` abre el diálogo a pedido.
 * `dialog` se dibuja una vez en la vista que usa el gancho.
 */
export function useTotpGuard() {
  const [abierto, setAbierto] = useState(false);
  const espera = useRef<Espera | null>(null);
  const confirm = useCallback(
    () =>
      new Promise<void>((resolve, reject) => {
        espera.current = { resolve, reject };
        setAbierto(true);
      }),
    [],
  );
  const run = useCallback(
    async <T,>(accion: () => Promise<T>): Promise<T> => {
      try {
        return await accion();
      } catch (e) {
        if (!needsTotp(e)) throw e;
        await confirm();
        return accion();
      }
    },
    [confirm],
  );
  const terminar = (ok: boolean) => {
    const pendiente = espera.current;
    espera.current = null;
    setAbierto(false);
    if (ok) pendiente?.resolve();
    else pendiente?.reject(new TotpCancelled());
  };
  const dialog = <TotpDialog open={abierto} onVerified={() => terminar(true)} onCancel={() => terminar(false)} />;
  return { run, confirm, dialog };
}
