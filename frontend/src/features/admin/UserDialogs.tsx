// Diálogos de la administración de personas (FE-83): alta, asignación de espacios a un operador y confirmación de cambios.
// Los formularios validan en el cliente lo evidente y dejan al núcleo la última palabra (sus errores llegan por el catálogo).
import { useId, useState, type ReactNode } from "react";
import { useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import type { UserAdmin } from "./api";
import { ROLES, type Rol } from "./UsersTable";
import "./registerMessages";

const CAMPO =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg placeholder:text-placeholder hover:border-fg-3 aria-invalid:border-critical";
export const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function Field({
  label,
  error,
  children,
  id,
}: {
  label: string;
  error?: string;
  children: ReactNode;
  id: string;
}) {
  return (
    <div className="grid gap-1">
      <label htmlFor={id} className="text-sm font-medium text-fg">
        {label}
      </label>
      {children}
      {error ? (
        <p id={`${id}-e`} role="alert" className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
    </div>
  );
}

export const fieldClass = CAMPO;

interface CreateProps {
  open: boolean;
  onClose: () => void;
  onCreate: (u: Pick<UserAdmin, "email" | "display_name" | "role">) => Promise<boolean>;
}

export function CreateUserDialog({ open, onClose, onCreate }: CreateProps) {
  const id = useId();
  const [email, setEmail] = useState("");
  const [nombre, setNombre] = useState("");
  const [rol, setRol] = useState<Rol>("user");
  const [errores, setErrores] = useState<{ email?: string; nombre?: string }>({});
  const [enviando, setEnviando] = useState(false);
  const cerrar = () => {
    setEmail("");
    setNombre("");
    setRol("user");
    setErrores({});
    onClose();
  };
  const enviar = async () => {
    const nuevos = {
      email: EMAIL_RE.test(email.trim()) ? undefined : t("admin.form.emailInvalid"),
      nombre: nombre.trim() && nombre.trim().length <= 120 ? undefined : t("admin.form.nameInvalid"),
    };
    setErrores(nuevos);
    if (nuevos.email || nuevos.nombre) return;
    setEnviando(true);
    const ok = await onCreate({ email: email.trim().toLowerCase(), display_name: nombre.trim(), role: rol });
    setEnviando(false);
    if (ok) cerrar();
  };
  return (
    <Dialog
      open={open}
      title={t("admin.create.title")}
      description={t("admin.create.hint")}
      onClose={cerrar}
      onSubmit={() => void enviar()}
      footer={
        <>
          <Button type="button" variant="outline" onClick={cerrar}>
            {t("identity.cancel")}
          </Button>
          <Button type="submit" disabled={enviando}>
            {t("admin.create.submit")}
          </Button>
        </>
      }
    >
      <Field id={`${id}-n`} label={t("admin.form.name")} error={errores.nombre}>
        <input
          id={`${id}-n`}
          value={nombre}
          onChange={(e) => setNombre(e.target.value)}
          autoComplete="off"
          className={CAMPO}
          aria-invalid={errores.nombre ? true : undefined}
          aria-describedby={errores.nombre ? `${id}-n-e` : undefined}
          autoFocus
        />
      </Field>
      <Field id={`${id}-m`} label={t("admin.form.email")} error={errores.email}>
        <input
          id={`${id}-m`}
          type="email"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          autoComplete="off"
          className={CAMPO}
          aria-invalid={errores.email ? true : undefined}
          aria-describedby={errores.email ? `${id}-m-e` : undefined}
        />
      </Field>
      <Field id={`${id}-r`} label={t("admin.form.role")}>
        <select id={`${id}-r`} value={rol} onChange={(e) => setRol(e.target.value as Rol)} className={CAMPO}>
          {ROLES.map((r) => (
            <option key={r} value={r}>
              {t(`role.${r}`)}
            </option>
          ))}
        </select>
      </Field>
    </Dialog>
  );
}

interface AssignProps {
  user: UserAdmin | null;
  onClose: () => void;
  onSave: (u: UserAdmin, spaceIds: string[]) => Promise<boolean>;
}

/** Montado solo con una persona elegida: cada apertura parte de una selección limpia. */
export function AssignmentsDialog({ user, onClose, onSave }: AssignProps) {
  return user ? <Asignacion user={user} onClose={onClose} onSave={onSave} /> : null;
}

function Asignacion({
  user,
  onClose,
  onSave,
}: {
  user: UserAdmin;
  onClose: () => void;
  onSave: AssignProps["onSave"];
}) {
  const { espacios, status } = useSpaces();
  const [elegidos, setElegidos] = useState<Set<string>>(new Set());
  const [enviando, setEnviando] = useState(false);
  const alternar = (id: string) =>
    setElegidos((previo) => {
      const siguiente = new Set(previo);
      if (siguiente.has(id)) siguiente.delete(id);
      else siguiente.add(id);
      return siguiente;
    });
  const guardar = async () => {
    setEnviando(true);
    const ok = await onSave(user, [...elegidos]);
    setEnviando(false);
    if (ok) onClose();
  };
  return (
    <Dialog
      open
      size="md"
      title={t("admin.assignTitle", { name: user.display_name })}
      description={t("admin.assignHint")}
      onClose={onClose}
      onSubmit={() => void guardar()}
      footer={
        <>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("identity.cancel")}
          </Button>
          <Button type="submit" disabled={enviando || status !== "success"}>
            {t("admin.assignSave", { n: elegidos.size })}
          </Button>
        </>
      }
    >
      {status === "pending" ? <Skeleton className="h-24" /> : null}
      {status === "error" ? <p className="text-sm text-critical-fg">{t("admin.spacesError")}</p> : null}
      {status === "success" && espacios.length === 0 ? (
        <p className="text-sm text-fg-2">{t("admin.noSpaces")}</p>
      ) : null}
      <fieldset className="grid max-h-72 gap-1 overflow-y-auto">
        <legend className="sr-only">{t("admin.col.spaces")}</legend>
        {espacios.map((e) => (
          <label
            key={e.space_id}
            className="flex min-h-(--row-h) items-center gap-2 rounded-inner px-2 text-sm text-fg hover:bg-hover"
          >
            <input
              type="checkbox"
              checked={elegidos.has(e.space_id)}
              onChange={() => alternar(e.space_id)}
              className="size-4 accent-(--accent)"
            />
            <span className="truncate">{e.name}</span>
          </label>
        ))}
      </fieldset>
    </Dialog>
  );
}

interface ConfirmProps {
  open: boolean;
  title: string;
  description: string;
  confirmLabel: string;
  danger?: boolean;
  onConfirm: () => void;
  onClose: () => void;
}

export function ConfirmDialog({ open, title, description, confirmLabel, danger, onConfirm, onClose }: ConfirmProps) {
  return (
    <Dialog
      open={open}
      title={title}
      description={description}
      onClose={onClose}
      onSubmit={onConfirm}
      footer={
        <>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("identity.cancel")}
          </Button>
          <Button
            type="submit"
            autoFocus
            className={danger ? "bg-critical text-on-accent hover:bg-critical-fg" : undefined}
          >
            {confirmLabel}
          </Button>
        </>
      }
    />
  );
}
