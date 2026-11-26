// Pestaña «Personas» (FE-83): búsqueda y filtros sobre las páginas ya cargadas, alta, cambio de rol o estado con
// confirmación y asignación de espacios. Como el MVP (usuarios/UsersTable), escribir en la búsqueda no genera peticiones.
import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { Search, UserPlus, UsersRound } from "lucide-react";
import { useDeferredValue, useId, useMemo, useState } from "react";
import { useMe } from "../../app/useSession";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { adminKeys, createUser, listUsers, setAssignments, updateUser, type UserAdmin } from "./api";
import { adminErrorText } from "./feedback";
import { AssignmentsDialog, ConfirmDialog, CreateUserDialog, fieldClass } from "./UserDialogs";
import { ROLES, UsersTable, type Rol } from "./UsersTable";
import "./registerMessages";

type Run = <T>(accion: () => Promise<T>) => Promise<T>;
type Cambio = { u: UserAdmin & { user_id: string }; role: Rol; status: NonNullable<UserAdmin["status"]> };
const ESTADOS = ["active", "pending", "disabled"] as const;

function useFiltro(usuarios: UserAdmin[]) {
  const [texto, setTexto] = useState("");
  const [rol, setRol] = useState<Rol | "">("");
  const [estado, setEstado] = useState<(typeof ESTADOS)[number] | "">("");
  const diferido = useDeferredValue(texto.trim().toLocaleLowerCase("es"));
  const filtrados = useMemo(
    () =>
      usuarios.filter(
        (u) =>
          (!rol || u.role === rol) &&
          (!estado || (u.status ?? "active") === estado) &&
          (!diferido || `${u.display_name} ${u.email}`.toLocaleLowerCase("es").includes(diferido)),
      ),
    [usuarios, rol, estado, diferido],
  );
  return { texto, setTexto, rol, setRol, estado, setEstado, filtrados };
}

export function PeoplePanel({ run, onNotice }: { run: Run; onNotice: (texto: string) => void }) {
  const me = useMe();
  const id = useId();
  const cliente = useQueryClient();
  const consulta = useInfiniteQuery({
    queryKey: adminKeys.users,
    queryFn: ({ pageParam }) => listUsers(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima) => ultima.next_cursor ?? undefined,
  });
  const usuarios = useMemo(() => consulta.data?.pages.flatMap((p) => p.items) ?? [], [consulta.data]);
  const f = useFiltro(usuarios);
  const [creando, setCreando] = useState(false);
  const [asignando, setAsignando] = useState<UserAdmin | null>(null);
  const [cambio, setCambio] = useState<Cambio | null>(null);
  const [ocupado, setOcupado] = useState<string | null>(null);
  const pendientes = usuarios.filter((u) => u.status === "pending").length;

  const ejecutar = async (clave: string | null, accion: () => Promise<unknown>, exito: string) => {
    setOcupado(clave);
    try {
      await run(accion);
      await cliente.invalidateQueries({ queryKey: adminKeys.users });
      onNotice(exito);
      return true;
    } catch (e) {
      const texto = adminErrorText(e);
      if (texto) onNotice(texto);
      return false;
    } finally {
      setOcupado(null);
    }
  };
  const aplicar = (c: Cambio) =>
    void ejecutar(
      c.u.user_id,
      () => updateUser({ ...c.u, role: c.role, status: c.status }),
      t("admin.saved", { name: c.u.display_name }),
    );
  const pedir = (u: UserAdmin, role: Rol, status: Cambio["status"]) =>
    u.user_id && setCambio({ u: { ...u, user_id: u.user_id }, role, status });

  return (
    <div className="grid gap-(--gap)">
      <div className="flex flex-wrap items-end gap-2">
        <div className="relative min-w-0 flex-1 basis-56">
          <label htmlFor={`${id}-q`} className="sr-only">
            {t("admin.search")}
          </label>
          <Search
            size={14}
            aria-hidden="true"
            className="pointer-events-none absolute top-1/2 left-2 -translate-y-1/2 text-fg-3"
          />
          <input
            id={`${id}-q`}
            type="search"
            value={f.texto}
            onChange={(e) => f.setTexto(e.target.value)}
            placeholder={t("admin.search")}
            className={`${fieldClass} pl-7`}
          />
        </div>
        <label className="sr-only" htmlFor={`${id}-r`}>
          {t("admin.filterRole")}
        </label>
        <select
          id={`${id}-r`}
          value={f.rol}
          onChange={(e) => f.setRol(e.target.value as Rol | "")}
          className={`${fieldClass} w-auto`}
        >
          <option value="">{t("admin.allRoles")}</option>
          {ROLES.map((r) => (
            <option key={r} value={r}>
              {t(`role.${r}`)}
            </option>
          ))}
        </select>
        <label className="sr-only" htmlFor={`${id}-s`}>
          {t("admin.filterStatus")}
        </label>
        <select
          id={`${id}-s`}
          value={f.estado}
          onChange={(e) => f.setEstado(e.target.value as typeof f.estado)}
          className={`${fieldClass} w-auto`}
        >
          <option value="">{t("admin.allStatuses")}</option>
          {ESTADOS.map((s) => (
            <option key={s} value={s}>
              {t(`admin.status.${s}`)}
            </option>
          ))}
        </select>
        <Button onClick={() => setCreando(true)}>
          <UserPlus size={16} aria-hidden="true" />
          {t("admin.create.open")}
        </Button>
      </div>
      {pendientes > 0 ? (
        <button
          type="button"
          onClick={() => f.setEstado("pending")}
          className="justify-self-start rounded-control bg-warn-bg px-2 py-1 text-sm font-medium text-warn-fg hover:underline"
        >
          {t(pendientes === 1 ? "admin.pendingOne" : "admin.pendingMany", { n: pendientes })}
        </button>
      ) : null}
      {consulta.status === "pending" ? <Skeleton className="h-48" /> : null}
      {consulta.status === "error" ? (
        <EmptyState
          icon={UsersRound}
          title={t("admin.listError")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
        />
      ) : null}
      {consulta.status === "success" && f.filtrados.length === 0 ? (
        <EmptyState
          icon={UsersRound}
          title={t(usuarios.length === 0 ? "admin.noPeople" : "admin.noMatches")}
          hint={t(usuarios.length === 0 ? "admin.noPeopleHint" : "admin.noMatchesHint")}
        />
      ) : null}
      {f.filtrados.length > 0 ? (
        <UsersTable
          users={f.filtrados}
          selfId={me.user_id}
          busyId={ocupado}
          onRole={(u, role) => pedir(u, role, u.status ?? "active")}
          onStatus={(u, status) => pedir(u, u.role, status)}
          onAssign={setAsignando}
        />
      ) : null}
      {consulta.hasNextPage ? (
        <Button
          variant="outline"
          className="justify-self-center"
          disabled={consulta.isFetchingNextPage}
          onClick={() => void consulta.fetchNextPage()}
        >
          {t(consulta.isFetchingNextPage ? "state.loading" : "admin.loadMore")}
        </Button>
      ) : null}
      <CreateUserDialog
        open={creando}
        onClose={() => setCreando(false)}
        onCreate={(u) => ejecutar(null, () => createUser(u), t("admin.created", { name: u.display_name }))}
      />
      <AssignmentsDialog
        user={asignando}
        onClose={() => setAsignando(null)}
        onSave={(u, ids) =>
          ejecutar(
            u.user_id ?? null,
            () => setAssignments(u.user_id ?? "", ids),
            t("admin.assigned", { name: u.display_name, n: ids.length }),
          )
        }
      />
      <ConfirmDialog
        open={cambio !== null}
        danger={cambio?.status === "disabled" || cambio?.u.role === "admin"}
        title={t("admin.confirmTitle")}
        description={cambio ? describir(cambio) : ""}
        confirmLabel={t("admin.confirm")}
        onClose={() => setCambio(null)}
        onConfirm={() => {
          if (cambio) aplicar(cambio);
          setCambio(null);
        }}
      />
    </div>
  );
}

function describir({ u, role, status }: Cambio): string {
  if (role !== u.role)
    return t("admin.confirmRole", { name: u.display_name, from: t(`role.${u.role}`), to: t(`role.${role}`) });
  if (status === "disabled") return t("admin.confirmDisable", { name: u.display_name });
  return t(u.status === "pending" ? "admin.confirmApprove" : "admin.confirmEnable", { name: u.display_name });
}
