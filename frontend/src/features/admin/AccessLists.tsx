// Listas de acceso del ingreso (FE-83, DLT-027): dominios y correos permitidos. Fuera de ellas el rechazo es por defecto,
// así que quitar una entrada se confirma; cada escritura pasa por la revalidación del segundo factor.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AtSign, Globe, Plus, Trash2, type LucideIcon } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { addDomain, addEmail, adminKeys, listDomains, listEmails, removeDomain, removeEmail } from "./api";
import { adminErrorText } from "./feedback";
import { ConfirmDialog, EMAIL_RE, Field, fieldClass } from "./UserDialogs";
import "./registerMessages";

type Run = <T>(accion: () => Promise<T>) => Promise<T>;
interface Entrada {
  key: string;
  label: string;
  note?: string | null;
}

const DOMINIO_RE = /^(?!-)[a-z0-9-]+(\.[a-z0-9-]+)+$/;

interface ListaProps {
  icon: LucideIcon;
  kind: "domain" | "email";
  status: "pending" | "error" | "success";
  items: Entrada[];
  onAdd: (valor: string, nota: string) => Promise<void>;
  onRemove: (e: Entrada) => Promise<void>;
  onNotice: (texto: string) => void;
}

function Lista({ icon, kind, status, items, onAdd, onRemove, onNotice }: ListaProps) {
  const id = useId();
  const [valor, setValor] = useState("");
  const [nota, setNota] = useState("");
  const [error, setError] = useState<string>();
  const [quitar, setQuitar] = useState<Entrada | null>(null);
  const valido = (v: string) => (kind === "email" ? EMAIL_RE.test(v) : DOMINIO_RE.test(v));
  const agregar = async () => {
    const limpio = valor.trim().toLowerCase().replace(/^@/, "");
    if (!valido(limpio)) return setError(t(`admin.${kind}.invalid`));
    setError(undefined);
    try {
      await onAdd(limpio, nota.trim());
      setValor("");
      setNota("");
      onNotice(t(`admin.${kind}.added`, { value: limpio }));
    } catch (e) {
      const texto = adminErrorText(e);
      if (texto) setError(texto);
    }
  };
  return (
    <div className="grid gap-(--gap)">
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void agregar();
        }}
        className="grid gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card sm:grid-cols-[1fr_1fr_auto] sm:items-start"
      >
        <Field id={`${id}-v`} label={t(`admin.${kind}.label`)} error={error}>
          <input
            id={`${id}-v`}
            value={valor}
            onChange={(e) => setValor(e.target.value)}
            placeholder={t(`admin.${kind}.example`)}
            inputMode={kind === "email" ? "email" : "url"}
            autoComplete="off"
            className={fieldClass}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? `${id}-v-e` : undefined}
          />
        </Field>
        {kind === "email" ? (
          <Field id={`${id}-n`} label={t("admin.email.note")}>
            <input
              id={`${id}-n`}
              value={nota}
              onChange={(e) => setNota(e.target.value)}
              maxLength={200}
              autoComplete="off"
              className={fieldClass}
            />
          </Field>
        ) : (
          <p className="text-xs text-fg-3 sm:pt-6">{t("admin.domain.hint")}</p>
        )}
        <Button type="submit" className="sm:mt-6">
          <Plus size={16} aria-hidden="true" />
          {t("admin.add")}
        </Button>
      </form>
      {status === "pending" ? <Skeleton className="h-32" /> : null}
      {status === "error" ? <EmptyState icon={icon} title={t("admin.listError")} hint={t("state.errorHint")} /> : null}
      {status === "success" && items.length === 0 ? (
        <EmptyState icon={icon} title={t(`admin.${kind}.empty`)} hint={t(`admin.${kind}.emptyHint`)} />
      ) : null}
      {items.length > 0 ? (
        <ul
          aria-label={t(`admin.${kind}.list`)}
          className="divide-y divide-border overflow-hidden rounded-card border border-border bg-surface shadow-card"
        >
          {items.map((e) => (
            <li
              key={e.key}
              className="motion-fade flex min-h-(--row-h) items-center gap-2 px-(--pad-card) py-1.5 starting:opacity-0"
            >
              <span className="min-w-0 flex-1">
                <span className="block truncate text-sm font-medium text-fg">{e.label}</span>
                {e.note ? <span className="block truncate text-xs text-fg-3">{e.note}</span> : null}
              </span>
              <Button
                variant="ghost"
                size="icon"
                onClick={() => setQuitar(e)}
                aria-label={t("admin.removeItem", { value: e.label })}
              >
                <Trash2 size={14} aria-hidden="true" />
              </Button>
            </li>
          ))}
        </ul>
      ) : null}
      <ConfirmDialog
        open={quitar !== null}
        danger
        title={t(`admin.${kind}.removeTitle`)}
        description={t(`admin.${kind}.removeHint`, { value: quitar?.label ?? "" })}
        confirmLabel={t("admin.remove")}
        onClose={() => setQuitar(null)}
        onConfirm={() => {
          const entrada = quitar;
          setQuitar(null);
          if (entrada)
            void onRemove(entrada)
              .then(() => onNotice(t(`admin.${kind}.removed`, { value: entrada.label })))
              .catch((err: unknown) => {
                const texto = adminErrorText(err);
                if (texto) onNotice(texto);
              });
        }}
      />
    </div>
  );
}

export function DomainsPanel({ run, onNotice }: { run: Run; onNotice: (texto: string) => void }) {
  const cliente = useQueryClient();
  const consulta = useQuery({ queryKey: adminKeys.domains, queryFn: listDomains });
  const refrescar = () => cliente.invalidateQueries({ queryKey: adminKeys.domains });
  const alta = useMutation({ mutationFn: (d: string) => run(() => addDomain(d)), onSuccess: refrescar });
  const baja = useMutation({ mutationFn: (d: string) => run(() => removeDomain(d)), onSuccess: refrescar });
  const items = (consulta.data ?? []).map((d) => ({ key: d.domain, label: d.domain }));
  return (
    <Lista
      icon={Globe}
      kind="domain"
      status={consulta.status}
      items={items}
      onNotice={onNotice}
      onAdd={async (v) => void (await alta.mutateAsync(v))}
      onRemove={async (e) => void (await baja.mutateAsync(e.key))}
    />
  );
}

export function EmailsPanel({ run, onNotice }: { run: Run; onNotice: (texto: string) => void }) {
  const cliente = useQueryClient();
  const consulta = useQuery({ queryKey: adminKeys.emails, queryFn: listEmails });
  const refrescar = () => cliente.invalidateQueries({ queryKey: adminKeys.emails });
  const alta = useMutation({
    mutationFn: (p: { v: string; n: string }) => run(() => addEmail(p.v, p.n)),
    onSuccess: refrescar,
  });
  const baja = useMutation({ mutationFn: (id: string) => run(() => removeEmail(id)), onSuccess: refrescar });
  const items = (consulta.data ?? []).map((e) => ({ key: e.allowed_email_id, label: e.email, note: e.note }));
  return (
    <Lista
      icon={AtSign}
      kind="email"
      status={consulta.status}
      items={items}
      onNotice={onNotice}
      onAdd={async (v, n) => void (await alta.mutateAsync({ v, n }))}
      onRemove={async (e) => void (await baja.mutateAsync(e.key))}
    />
  );
}
