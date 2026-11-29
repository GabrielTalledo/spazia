// Política de reservas por espacio (FE-08): franja, duraciones, anticipación, cupos y plazo de cancelación, con
// validación en línea alineada al servidor, y lista de espera y liberación (FE-05, FE-06). Base: PolicyForm de ReservasConfig del MVP, adaptado a los tokens de Spazia.
import { Save } from "lucide-react";
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Switch } from "../../components/ui/Switch";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import type { BookingPolicy } from "./api";
import { useSavePolicy } from "./hooks";
import { describeError, fieldIssues, validatePolicy, type Message, type PolicyField } from "./model";
import { describedBy, FIELD, Notice } from "./parts";

const CAMPOS: { k: PolicyField; key: Key; unit: Key; hint?: Key; optional?: boolean }[] = [
  { k: "slot_minutes", key: "bookings.policy.slot", unit: "bookings.policy.unit.min" },
  { k: "min_minutes", key: "bookings.policy.min", unit: "bookings.policy.unit.min" },
  { k: "max_minutes", key: "bookings.policy.max", unit: "bookings.policy.unit.min" },
  { k: "max_advance_days", key: "bookings.policy.advance", unit: "bookings.policy.unit.days" },
  { k: "max_active_per_user", key: "bookings.policy.active", unit: "bookings.policy.unit.count" },
  { k: "max_per_day_per_user", key: "bookings.policy.daily", unit: "bookings.policy.unit.count", optional: true },
  {
    k: "cancel_deadline_minutes",
    key: "bookings.policy.cancel",
    unit: "bookings.policy.unit.min",
    hint: "bookings.policy.cancelHint",
  },
  {
    k: "no_show_release_minutes",
    key: "bookings.policy.release",
    unit: "bookings.policy.unit.min",
    hint: "bookings.policy.releaseHint",
  },
  {
    k: "waitlist_offer_minutes",
    key: "bookings.policy.offer",
    unit: "bookings.policy.unit.min",
    hint: "bookings.policy.offerHint",
    optional: true,
  },
];

const INTERRUPTORES: { k: "waitlist_enabled" | "check_in_required"; key: Key; hint: Key }[] = [
  { k: "waitlist_enabled", key: "bookings.policy.waitlist", hint: "bookings.policy.waitlistHint" },
  { k: "check_in_required", key: "bookings.policy.checkIn", hint: "bookings.policy.checkInHint" },
];

const aMarcas = (p: BookingPolicy) => ({
  waitlist_enabled: p.waitlist_enabled,
  check_in_required: p.check_in_required ?? false,
});

type Draft = Record<PolicyField, string>;
const aBorrador = (p: BookingPolicy): Draft =>
  Object.fromEntries(CAMPOS.map((c) => [c.k, p[c.k] === undefined ? "" : String(p[c.k])])) as Draft;

function aPolitica(base: BookingPolicy, d: Draft): BookingPolicy {
  const n = (v: string) => (v.trim() === "" ? Number.NaN : Number(v));
  const p: Record<string, unknown> = { ...base };
  for (const c of CAMPOS) {
    if (c.optional && d[c.k].trim() === "") delete p[c.k];
    else p[c.k] = n(d[c.k]);
  }
  return p as BookingPolicy;
}

export function PolicyTab({ spaceId, policy }: { spaceId: string; policy: BookingPolicy }) {
  const guardar = useSavePolicy(spaceId);
  const [borrador, setBorrador] = useState<Draft>(() => aBorrador(policy));
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const [servidor, setServidor] = useState<Set<string>>(new Set());
  const [marcas, setMarcas] = useState(() => aMarcas(policy));
  const original = aBorrador(policy);
  const cambiado =
    CAMPOS.some((c) => borrador[c.k] !== original[c.k]) ||
    INTERRUPTORES.some((i) => marcas[i.k] !== aMarcas(policy)[i.k]);
  const propuesta = { ...aPolitica(policy, borrador), ...marcas };
  const errores = validatePolicy(propuesta);
  const hayErrores = Object.keys(errores).length > 0;

  const enviar = (e: FormEvent) => {
    e.preventDefault();
    if (hayErrores || !cambiado) return;
    guardar.mutate(propuesta, {
      onSuccess: (p) => {
        setBorrador(aBorrador(p ?? propuesta));
        setServidor(new Set());
        setAviso({ kind: "ok", message: { key: "bookings.policy.saved" } });
      },
      onError: (err) => {
        setServidor(fieldIssues(err));
        setAviso({ kind: "error", message: describeError(err) });
      },
    });
  };

  return (
    <Module title={t("bookings.policy.title")} className="max-w-3xl">
      <p className="max-w-prose text-sm text-fg-2">{t("bookings.policy.hint")}</p>
      <form noValidate onSubmit={enviar} className="flex flex-col gap-3">
        <div className="grid gap-3 sm:grid-cols-2">
          {CAMPOS.map((c) => {
            const id = `pol-${c.k.replace(/_/g, "-")}`;
            const error: Message | null =
              cambiado || servidor.size
                ? (errores[c.k] ?? (servidor.has(c.k) ? { key: "bookings.policy.serverField" } : null))
                : null;
            return (
              <div key={c.k} className="flex min-w-0 flex-col gap-1">
                <label htmlFor={id} className="text-sm font-medium text-fg">
                  {t(c.key)}
                </label>
                <div className="flex items-center gap-2">
                  <input
                    id={id}
                    type="number"
                    inputMode="numeric"
                    min={0}
                    value={borrador[c.k]}
                    aria-invalid={Boolean(error) || undefined}
                    aria-describedby={describedBy(id, Boolean(c.hint), Boolean(error))}
                    onChange={(e) => {
                      setBorrador((b) => ({ ...b, [c.k]: e.target.value }));
                      setAviso(null);
                      setServidor((s) => {
                        if (!s.has(c.k)) return s;
                        const n = new Set(s);
                        n.delete(c.k);
                        return n;
                      });
                    }}
                    className={cn(FIELD, "num w-28")}
                  />
                  <span className="text-sm text-fg-2">{t(c.unit)}</span>
                </div>
                {c.hint ? (
                  <p id={`${id}-h`} className="text-xs text-fg-3">
                    {t(c.hint)}
                  </p>
                ) : null}
                {error ? (
                  <p id={`${id}-e`} className="text-xs text-critical-fg">
                    {t(error.key, error.params)}
                  </p>
                ) : null}
              </div>
            );
          })}
        </div>
        <div className="flex flex-col divide-y divide-border border-y border-border">
          {INTERRUPTORES.map((i) => (
            <div key={i.k} className="flex items-start justify-between gap-3 py-2">
              <div className="min-w-0">
                <label htmlFor={`pol-${i.k}`} className="text-sm font-medium text-fg">
                  {t(i.key)}
                </label>
                <p id={`pol-${i.k}-h`} className="text-xs text-fg-3">
                  {t(i.hint)}
                </p>
              </div>
              <Switch
                id={`pol-${i.k}`}
                checked={marcas[i.k]}
                aria-describedby={`pol-${i.k}-h`}
                onCheckedChange={(v) => {
                  setMarcas((m) => ({ ...m, [i.k]: v }));
                  setAviso(null);
                }}
              />
            </div>
          ))}
        </div>
        {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
        <div className="flex flex-wrap gap-2">
          <Button type="submit" disabled={guardar.isPending || !cambiado || hayErrores}>
            <Save size={14} aria-hidden="true" />
            {guardar.isPending ? t("bookings.policy.saving") : t("bookings.policy.save")}
          </Button>
          <Button
            type="button"
            variant="ghost"
            disabled={!cambiado || guardar.isPending}
            onClick={() => {
              setBorrador(original);
              setMarcas(aMarcas(policy));
              setServidor(new Set());
              setAviso(null);
            }}
          >
            {t("bookings.policy.discard")}
          </Button>
        </div>
      </form>
    </Module>
  );
}
