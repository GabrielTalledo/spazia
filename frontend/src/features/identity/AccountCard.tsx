// Cuenta de la persona (FE-107, SD-10): avatar estable, nombre, correo, rol, espacios asignados, segundo factor y sesión.
// Importado del MVP (usuarios/SessionCard) y adaptado: sin modo de desarrollo ni datos del proveedor, con el rol de /me.
import { LogOut, MonitorSmartphone, ShieldCheck, ShieldAlert } from "lucide-react";
import { useState, type ReactNode } from "react";
import type { Me } from "../../api/types";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { logout } from "./api";
import { Avatar } from "./Avatar";
import "./registerMessages";

function Fila({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid gap-0.5 border-b border-border py-2 last:border-b-0 sm:grid-cols-[10rem_1fr] sm:gap-3">
      <dt className="text-xs font-medium text-fg-3 sm:pt-0.5">{label}</dt>
      <dd className="min-w-0 text-sm break-words text-fg">{children}</dd>
    </div>
  );
}

interface Props {
  me: Me;
  /** Revalida el segundo factor a pedido (abre el diálogo del código). */
  onConfirmIdentity: () => void;
  verifiedRecently: boolean;
}

export function AccountCard({ me, onConfirmIdentity, verifiedRecently }: Props) {
  const [saliendo, setSaliendo] = useState(false);
  const salir = async () => {
    setSaliendo(true);
    await logout().catch(() => undefined);
    window.location.assign("/login");
  };
  const asignados = me.space_ids?.length ?? 0;
  return (
    <section
      aria-labelledby="account-title"
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex min-w-0 items-center gap-3">
        <Avatar id={me.user_id} name={me.display_name} size="lg" />
        <div className="min-w-0 flex-1">
          <h2 id="account-title" className="truncate text-title font-semibold text-fg">
            {me.display_name}
          </h2>
          {me.email ? <p className="truncate text-sm text-fg-2">{me.email}</p> : null}
        </div>
        <span className="shrink-0 rounded-chip bg-accent-soft px-2 py-0.5 text-xs font-medium text-accent">
          {t(`role.${me.role}`)}
        </span>
      </div>
      <dl>
        <Fila label={t("account.role")}>{t(`account.roleHint.${me.role}`)}</Fila>
        {me.role === "operator" ? (
          <Fila label={t("account.spaces")}>
            {asignados === 0
              ? t("account.noSpaces")
              : t(asignados === 1 ? "account.spacesOne" : "account.spacesMany", { n: asignados })}
          </Fila>
        ) : null}
        {me.role === "admin" ? (
          <Fila label={t("account.twoStep")}>
            <span className="flex flex-wrap items-center gap-2">
              <span className="inline-flex items-center gap-1 text-ok-fg">
                <ShieldCheck size={14} aria-hidden="true" />
                {t(verifiedRecently ? "account.twoStepRecent" : "account.twoStepOn")}
              </span>
              <Button variant="outline" onClick={onConfirmIdentity}>
                <ShieldAlert size={14} aria-hidden="true" />
                {t("account.confirmIdentity")}
              </Button>
            </span>
          </Fila>
        ) : null}
        <Fila label={t("account.session")}>
          <span className="flex flex-wrap items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1">
              <MonitorSmartphone size={14} aria-hidden="true" className="text-fg-3" />
              {t("account.thisDevice")}
            </span>
            <Button variant="outline" disabled={saliendo} onClick={() => void salir()}>
              <LogOut size={14} aria-hidden="true" />
              {t("account.logout")}
            </Button>
          </span>
        </Fila>
      </dl>
    </section>
  );
}
