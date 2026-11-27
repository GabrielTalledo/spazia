// Módulo «Mis datos» del perfil (FE-94, RG-07, RS-04): exportar la copia personal y eliminar la cuenta con confirmación escrita.
// Sin equivalente en el MVP; base: las tarjetas de ProfileView (misma estructura y tokens). Eliminar pide el segundo factor si venció.
import { Download, ShieldAlert, Trash2 } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../../components/ui/Button";
import { registerMessages, t } from "../../../i18n";
import { Dialog } from "../Dialog";
import { problemCode } from "../http";
import { TotpCancelled, useTotpGuard } from "../TotpDialog";
import { eraseMyAccount, prepareExport, type DataExport } from "./api";
import { privacyMessages } from "./messages";

registerMessages(privacyMessages);

const VIGENCIA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeStyle: "short" });

function Exportar() {
  const [estado, setEstado] = useState<"idle" | "working" | "error">("idle");
  const [listo, setListo] = useState<DataExport | null>(null);
  const preparar = async () => {
    setEstado("working");
    try {
      setListo(await prepareExport());
      setEstado("idle");
    } catch {
      setEstado("error");
    }
  };
  return (
    <div className="grid content-start gap-2">
      <div>
        <h3 className="text-sm font-semibold text-fg">{t("privacy.export.title")}</h3>
        <p className="text-xs text-fg-3">{t("privacy.export.hint")}</p>
      </div>
      <div className="flex flex-wrap items-center gap-2">
        <Button variant="outline" disabled={estado === "working"} onClick={() => void preparar()}>
          <Download size={14} aria-hidden="true" />
          {t(estado === "working" ? "privacy.export.preparing" : "privacy.export.prepare")}
        </Button>
        {listo ? (
          <a
            href={listo.url}
            download="mis-datos.json"
            className="motion-fade inline-flex h-(--control-h) items-center gap-2 rounded-control bg-accent px-3 text-base font-medium text-on-accent hover:bg-accent-hover focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none starting:translate-y-0.5 starting:opacity-0"
          >
            <Download size={14} aria-hidden="true" />
            {t("privacy.export.download")}
          </a>
        ) : null}
      </div>
      <p role="status" aria-live="polite" className="text-xs text-fg-2">
        {listo ? t("privacy.export.ready", { when: VIGENCIA.format(new Date(listo.expires_at)) }) : ""}
      </p>
      {estado === "error" ? (
        <p role="alert" className="text-xs text-critical-fg">
          {t("privacy.export.error")}
        </p>
      ) : null}
    </div>
  );
}

function Eliminar() {
  const id = useId();
  const { run, dialog } = useTotpGuard();
  const [abierto, setAbierto] = useState(false);
  const [texto, setTexto] = useState("");
  const [trabajando, setTrabajando] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const palabra = t("privacy.erase.word");
  const cerrar = () => {
    if (trabajando) return;
    setAbierto(false);
    setTexto("");
    setError(null);
  };
  const confirmar = async () => {
    if (texto.trim().toLocaleUpperCase("es") !== palabra) return;
    setTrabajando(true);
    setError(null);
    try {
      await run(eraseMyAccount);
      window.location.assign("/login");
    } catch (e) {
      if (!(e instanceof TotpCancelled))
        setError(t(problemCode(e) === "last_admin" ? "privacy.erase.lastAdmin" : "privacy.erase.error"));
      setTrabajando(false);
    }
  };
  return (
    <div className="grid content-start gap-2">
      <div>
        <h3 className="text-sm font-semibold text-fg">{t("privacy.erase.title")}</h3>
        <p className="text-xs text-fg-3">{t("privacy.erase.hint")}</p>
      </div>
      <Button
        variant="outline"
        className="justify-self-start border-critical text-critical-fg hover:bg-critical-bg"
        onClick={() => setAbierto(true)}
      >
        <Trash2 size={14} aria-hidden="true" />
        {t("privacy.erase.open")}
      </Button>
      <Dialog
        open={abierto}
        title={t("privacy.erase.dialogTitle")}
        description={t("privacy.erase.dialogLead")}
        onClose={cerrar}
        onSubmit={() => void confirmar()}
        footer={
          <>
            <Button type="button" variant="outline" onClick={cerrar} disabled={trabajando}>
              {t("identity.cancel")}
            </Button>
            <Button
              type="submit"
              disabled={trabajando || texto.trim().toLocaleUpperCase("es") !== palabra}
              className="bg-critical text-on-accent hover:bg-critical-fg"
            >
              {t(trabajando ? "privacy.erase.working" : "privacy.erase.confirm")}
            </Button>
          </>
        }
      >
        <ul className="grid list-disc gap-0.5 pl-5 text-sm text-fg">
          <li>{t("privacy.erase.item.profile")}</li>
          <li>{t("privacy.erase.item.notices")}</li>
          <li>{t("privacy.erase.item.assistant")}</li>
          <li>{t("privacy.erase.item.access")}</li>
        </ul>
        <p className="text-xs text-fg-2">{t("privacy.erase.keep")}</p>
        <div className="grid gap-1">
          <label htmlFor={`${id}-w`} className="text-sm font-medium text-fg">
            {t("privacy.erase.confirmLabel", { word: palabra })}
          </label>
          <input
            id={`${id}-w`}
            type="text"
            value={texto}
            autoComplete="off"
            spellCheck={false}
            onChange={(e) => setTexto(e.target.value)}
            className="h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg hover:border-fg-3"
          />
        </div>
        {error ? (
          <p role="alert" className="text-xs text-critical-fg">
            {error}
          </p>
        ) : null}
      </Dialog>
      {dialog}
    </div>
  );
}

export function PrivacyPanel() {
  return (
    <section
      aria-labelledby="privacy-title"
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <ShieldAlert size={16} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id="privacy-title" className="text-base font-semibold text-fg">
            {t("privacy.title")}
          </h2>
          <p className="text-xs text-fg-3">{t("privacy.hint")}</p>
        </div>
      </div>
      <div className="grid gap-4 sm:grid-cols-2">
        <Exportar />
        <Eliminar />
      </div>
    </section>
  );
}
