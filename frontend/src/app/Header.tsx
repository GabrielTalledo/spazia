// Cabecera de SPEC-004 §2.9: botón de barra, marca, estado de conexión y persona. Sin selector de espacio hasta que haya espacios.
import { Menu, PanelLeftClose, PanelLeftOpen, Wifi, WifiOff } from "lucide-react";
import { Button } from "../components/ui/Button";
import { t } from "../i18n";
import { cn } from "../lib/cn";
import { setPref } from "../theme/store";
import { usePrefs } from "../theme/usePrefs";
import { useOnline } from "./useOnline";
import { useMe } from "./useSession";

interface Props {
  movil: boolean;
  alAbrirMenu: () => void;
}

export function Header({ movil, alAbrirMenu }: Props) {
  const me = useMe();
  const prefs = usePrefs();
  const conectado = useOnline();
  const plegada = prefs.sidebarCollapsed;
  const Alternar = plegada ? PanelLeftOpen : PanelLeftClose;
  const Conexion = conectado ? Wifi : WifiOff;
  return (
    <header className="flex h-(--header-h) shrink-0 items-center gap-2 border-b border-border bg-surface px-2">
      {movil ? (
        <Button variant="ghost" size="icon" onClick={alAbrirMenu} aria-label={t("shell.openMenu")}>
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
      <span className="font-display text-title font-semibold text-fg">{t("app.name")}</span>
      <span className="flex-1" />
      <span className={cn("flex items-center gap-1 text-sm", conectado ? "text-ok-fg" : "text-warn-fg")}>
        <Conexion size={16} aria-hidden="true" />
        <span className="max-sm:sr-only">{conectado ? t("shell.online") : t("shell.offline")}</span>
      </span>
      <span className="flex min-w-0 flex-col items-end leading-tight">
        <span className="max-w-32 truncate text-sm font-medium text-fg">{me.display_name}</span>
        <span className="text-xs text-fg-3">{t(`role.${me.role}`)}</span>
      </span>
    </header>
  );
}
