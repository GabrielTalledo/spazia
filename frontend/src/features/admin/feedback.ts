// Mensajes de resultado de la administración (FE-83): cada código del núcleo tiene su texto del catálogo; nunca el detalle crudo.
import { t } from "../../i18n";
import { problemCode, problemStatus } from "../identity/http";
import { TotpCancelled } from "../identity/TotpDialog";
import "./registerMessages";

/** Texto para un fallo; `null` si la persona canceló la confirmación de identidad. */
export function adminErrorText(e: unknown): string | null {
  if (e instanceof TotpCancelled) return null;
  const codigo = problemCode(e);
  if (codigo === "last_admin") return t("admin.error.lastAdmin");
  if (codigo === "email_taken") return t("admin.error.emailTaken");
  const estado = problemStatus(e);
  if (estado === 409) return t("admin.error.duplicate");
  if (estado === 400 || estado === 422) return t("admin.error.invalid");
  if (estado === 403) return t("admin.error.forbidden");
  if (estado === 404) return t("admin.error.notFound");
  return t("admin.error.generic");
}
