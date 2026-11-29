// Cargando, error y vacío comunes de las listas de encuestas (FE-38).
import { TriangleAlert, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t, type Key } from "../../i18n";
import { Rows } from "../comms/parts";

export function ListState({
  list,
  icon,
  titleKey,
  hintKey,
  children,
}: {
  list: { status: "pending" | "error" | "success"; items: readonly unknown[]; refetch: () => unknown };
  icon: LucideIcon;
  /** Texto del estado vacío. */
  titleKey: Key;
  hintKey: Key;
  children: ReactNode;
}) {
  if (list.status === "pending") return <Rows />;
  if (list.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("survey.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void list.refetch()}>{t("state.retry")}</Button>}
      />
    );
  return list.items.length ? <>{children}</> : <EmptyState icon={icon} title={t(titleKey)} hint={t(hintKey)} />;
}
