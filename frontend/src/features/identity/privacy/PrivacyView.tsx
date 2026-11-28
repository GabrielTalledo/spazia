// Vista «Privacidad» (/privacy, FE-94, SPEC-018 R5 a R7): plazos de conservación, descarga de los datos y eliminación de la cuenta.
// Para cualquier rol con sesión. Sin equivalente en el MVP; base: la estructura de ProfileView (encabezado y tarjetas de la misma rejilla).
import { registerMessages, t } from "../../../i18n";
import { PrivacyPanel } from "./PrivacyPanel";
import { RetentionPanel } from "./RetentionPanel";
import { privacyMessages } from "./messages";

registerMessages(privacyMessages);

export default function PrivacyView() {
  return (
    <div className="grid gap-(--gap) pb-(--gap)">
      <header className="grid gap-1">
        <h1 className="text-title font-semibold text-fg">{t("route.privacy")}</h1>
        <p className="text-sm text-fg-2">{t("privacy.view.hint")}</p>
      </header>
      <RetentionPanel />
      <PrivacyPanel />
    </div>
  );
}
