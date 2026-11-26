// Personas con acceso (FE-83, SD-10): rol, estado y espacios asignados; la propia cuenta no se degrada ni se desactiva.
// Importado del MVP (usuarios/UsersTable) y adaptado: filas por persona que se apilan a 390 px, páginas por cursor y tipos generados.
import { MapPin, UserCheck, UserX } from "lucide-react";
import { useId } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Avatar } from "../identity/Avatar";
import type { UserAdmin } from "./api";
import "./registerMessages";

export type Rol = UserAdmin["role"];
export const ROLES: Rol[] = ["user", "operator", "admin"];
export const COLUMNAS = "md:grid-cols-[minmax(0,2fr)_9rem_7rem_minmax(0,1fr)_8.5rem]";

const ESTADO = {
  active: "bg-ok-bg text-ok-fg",
  pending: "bg-warn-bg text-warn-fg",
  disabled: "bg-nodata-bg text-nodata-fg",
} as const;

export interface RowActions {
  onRole: (u: UserAdmin, rol: Rol) => void;
  onStatus: (u: UserAdmin, estado: "active" | "disabled") => void;
  onAssign: (u: UserAdmin) => void;
}

interface FilaProps extends RowActions {
  u: UserAdmin;
  propia: boolean;
  ocupada: boolean;
}

function Accion({ u, propia, ocupada, onStatus }: FilaProps) {
  const estado = u.status ?? "active";
  if (propia || !u.user_id) return null;
  if (estado === "active") {
    return (
      <Button variant="outline" disabled={ocupada} onClick={() => onStatus(u, "disabled")}>
        <UserX size={14} aria-hidden="true" />
        {t("admin.disable")}
      </Button>
    );
  }
  return (
    <Button
      variant={estado === "pending" ? "default" : "outline"}
      disabled={ocupada}
      onClick={() => onStatus(u, "active")}
    >
      <UserCheck size={14} aria-hidden="true" />
      {t(estado === "pending" ? "admin.approve" : "admin.enable")}
    </Button>
  );
}

function Fila(props: FilaProps) {
  const { u, propia, ocupada, onRole, onAssign } = props;
  const idRol = useId();
  const estado = u.status ?? "active";
  return (
    <li
      className={cn(
        "grid grid-cols-[1fr_auto] items-center gap-x-3 gap-y-2 px-(--pad-card) py-2",
        "transition-opacity duration-(--dur-base) ease-spazia",
        COLUMNAS,
        ocupada && "opacity-60",
      )}
    >
      <div className="col-span-2 flex min-w-0 items-center gap-2 md:col-span-1">
        <Avatar id={u.user_id ?? u.email} name={u.display_name} />
        <div className="min-w-0">
          <p className="truncate text-sm font-medium text-fg">
            {u.display_name}
            {propia ? <span className="ml-1 text-xs font-normal text-fg-3">{t("admin.you")}</span> : null}
          </p>
          <p className="truncate text-xs text-fg-3">{u.email}</p>
        </div>
      </div>
      <div>
        <label htmlFor={idRol} className="sr-only">
          {t("admin.roleOf", { name: u.display_name })}
        </label>
        <select
          id={idRol}
          value={u.role}
          disabled={propia || ocupada || !u.user_id}
          onChange={(e) => onRole(u, e.target.value as Rol)}
          className="h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-sm text-fg hover:border-fg-3 disabled:opacity-60"
        >
          {ROLES.map((r) => (
            <option key={r} value={r}>
              {t(`role.${r}`)}
            </option>
          ))}
        </select>
      </div>
      <span
        className={cn(
          "justify-self-end rounded-chip px-2 py-0.5 text-xs font-medium md:justify-self-start",
          ESTADO[estado],
        )}
      >
        {t(`admin.status.${estado}`)}
      </span>
      <div className="min-w-0">
        {u.role === "operator" && u.user_id ? (
          <Button variant="ghost" disabled={ocupada} onClick={() => onAssign(u)} className="px-2">
            <MapPin size={14} aria-hidden="true" />
            {t("admin.assign")}
          </Button>
        ) : (
          <span className="text-xs text-fg-3 max-md:hidden">
            {t(u.role === "admin" ? "admin.allSpaces" : "admin.publicSpaces")}
          </span>
        )}
      </div>
      <div className="justify-self-end">
        <Accion {...props} />
      </div>
    </li>
  );
}

interface Props extends RowActions {
  users: UserAdmin[];
  selfId: string;
  busyId: string | null;
}

export function UsersTable({ users, selfId, busyId, ...acciones }: Props) {
  return (
    <div className="overflow-hidden rounded-card border border-border bg-surface shadow-card">
      <div
        aria-hidden="true"
        className={cn(
          "hidden gap-x-3 border-b border-border bg-sunken px-(--pad-card) py-1.5 text-xs font-medium text-fg-3 md:grid",
          COLUMNAS,
        )}
      >
        <span>{t("admin.col.person")}</span>
        <span>{t("admin.col.role")}</span>
        <span>{t("admin.col.status")}</span>
        <span>{t("admin.col.spaces")}</span>
        <span className="text-right">{t("admin.col.actions")}</span>
      </div>
      <ul className="divide-y divide-border" aria-label={t("admin.peopleList")}>
        {users.map((u) => (
          <Fila
            key={u.user_id ?? u.email}
            u={u}
            propia={u.user_id === selfId}
            ocupada={busyId !== null && busyId === u.user_id}
            {...acciones}
          />
        ))}
      </ul>
    </div>
  );
}
