// Ruta pública de ingreso (FE-107): hasta que exista el ingreso real explica la situación y no inventa un formulario.
import { LogIn } from "lucide-react";
import { EmptyState } from "../components/ui/EmptyState";
import { t } from "../i18n";

export function LoginView() {
  return (
    <main className="mx-auto flex min-h-dvh max-w-md flex-col justify-center gap-(--gap) p-(--gap)">
      <h1 className="text-title text-fg">{t("app.name")}</h1>
      <EmptyState icon={LogIn} title={t("login.unavailableTitle")} hint={t("login.unavailableHint")} />
    </main>
  );
}
