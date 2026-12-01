// Cabecera de SPEC-004 §2.9 e IUI-F0-07: botón de barra, marca, selector de espacio (solo en el panel), estado de conexión y menú de la cuenta (avatar FE-107).
import { Menu, PanelLeftClose, PanelLeftOpen } from "lucide-react";
import type { Ref } from "react";
import { useLocation } from "react-router";
import { Button } from "../components/ui/Button";
import { AccountMenu } from "../features/identity/AccountMenu";
import { NoticeBell } from "../features/notifications/NoticeBell";
import { t } from "../i18n";
import { setPref } from "../theme/store";
import { usePrefs } from "../theme/usePrefs";
import { ConnectionStatus } from "./ConnectionStatus";
import { GlobalSearch } from "./GlobalSearch";
import { SpaceSelect } from "./SpaceSelect";
import { useMe } from "./useSession";

interface Props {
  movil: boolean;
  alAbrirMenu: () => void;
  menuRef: Ref<HTMLButtonElement>;
  bloqueada?: boolean;
}

export function Header({ movil, alAbrirMenu, menuRef, bloqueada }: Props) {
  const me = useMe();
  const prefs = usePrefs();
  const { pathname } = useLocation();
  const plegada = prefs.sidebarCollapsed;
  const Alternar = plegada ? PanelLeftOpen : PanelLeftClose;
  return (
    <header
      inert={bloqueada}
      className="flex h-(--header-h) shrink-0 items-center gap-2 border-b border-border bg-surface px-2"
    >
      {movil ? (
        <Button ref={menuRef} variant="ghost" size="icon" onClick={alAbrirMenu} aria-label={t("shell.openMenu")}>
          <Menu size={16} aria-hidden="true" />
        </Button>
      ) : (
        <Button
          variant="ghost"
          size="icon"
          onClick={() => setPref("sidebarCollapsed", !plegada)}
          aria-label={t(plegada ? "shell.expandSidebar" : "shell.collapseSidebar")}
        >
          <Alternar size={16} aria-hidden="true" />
        </Button>
      )}
      <span className="font-display text-title font-semibold text-fg max-sm:sr-only">{t("app.name")}</span>
      {pathname === "/panel" ? <SpaceSelect /> : null}
      <span className="flex-1" />
      <GlobalSearch />
      <ConnectionStatus />
      <NoticeBell />
      <AccountMenu id={me.user_id} name={me.display_name} roleLabel={t(`role.${me.role}`)} />
    </header>
  );
}
