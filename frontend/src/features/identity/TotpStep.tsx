// Segundo paso del ingreso del administrador (D-09, FE-107): valida el código o, la primera vez, da de alta el factor
// y muestra una sola vez los códigos de recuperación. El alta solo se pide con un clic (repetirla cambia la clave).
import { Check, Copy, Download, KeyRound, ShieldCheck, Smartphone } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { secretOf, startTotpEnrollment, verifyTotp } from "./api";
import { CodeField, isCompleteCode } from "./CodeField";
import { problemStatus } from "./http";
import { totpErrorText } from "./TotpDialog";
import "./registerMessages";

type Paso =
  { kind: "verify" } | { kind: "intro" } | { kind: "enroll"; uri: string } | { kind: "codes"; codes: string[] };

interface Props {
  enrolled: boolean;
  onDone: () => void;
}

function CopyButton({ text, label }: { text: string; label: string }) {
  const [copiado, setCopiado] = useState(false);
  const copiar = async () => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiado(true);
      setTimeout(() => setCopiado(false), 1600);
    } catch {
      setCopiado(false);
    }
  };
  const Icono = copiado ? Check : Copy;
  return (
    <Button type="button" variant="outline" onClick={() => void copiar()}>
      <Icono size={16} aria-hidden="true" />
      <span aria-live="polite">{copiado ? t("identity.copied") : label}</span>
    </Button>
  );
}

function descargar(codigos: string[]) {
  const texto = `${t("totp.fileHeader")}\n\n${codigos.join("\n")}\n`;
  const enlace = document.createElement("a");
  enlace.href = URL.createObjectURL(new Blob([texto], { type: "text/plain;charset=utf-8" }));
  enlace.download = t("totp.fileName");
  enlace.click();
  URL.revokeObjectURL(enlace.href);
}

function RecoveryCodes({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  const [guardados, setGuardados] = useState(false);
  return (
    <div className="grid gap-3">
      <ol className="num grid grid-cols-2 gap-1 rounded-inner border border-border bg-sunken p-3 font-mono text-base text-fg sm:grid-cols-3">
        {codes.map((c) => (
          <li key={c} className="text-center">
            {c}
          </li>
        ))}
      </ol>
      <div className="flex flex-wrap gap-2">
        <CopyButton text={codes.join("\n")} label={t("totp.copyCodes")} />
        <Button type="button" variant="outline" onClick={() => descargar(codes)}>
          <Download size={16} aria-hidden="true" />
          {t("totp.downloadCodes")}
        </Button>
      </div>
      <label className="flex items-start gap-2 text-sm text-fg">
        <input
          type="checkbox"
          checked={guardados}
          onChange={(e) => setGuardados(e.target.checked)}
          className="mt-0.5 size-4 accent-(--accent)"
        />
        {t("totp.savedCodes")}
      </label>
      <Button type="button" disabled={!guardados} onClick={onDone}>
        {t("totp.continue")}
      </Button>
    </div>
  );
}

function Enrollment({ uri }: { uri: string }) {
  const clave = secretOf(uri);
  return (
    <ol className="grid gap-3 text-sm text-fg-2">
      <li className="grid gap-2">
        <span className="flex items-center gap-2 font-medium text-fg">
          <Smartphone size={16} aria-hidden="true" className="text-fg-3" />
          {t("totp.enrollStep1")}
        </span>
        <p className="num rounded-inner border border-border bg-sunken px-3 py-2 font-mono text-base break-all text-fg">
          {clave}
        </p>
        <div className="flex flex-wrap gap-2">
          <CopyButton text={clave.replace(/\s/g, "")} label={t("totp.copyKey")} />
          <Button asChild variant="ghost">
            <a href={uri}>{t("totp.openApp")}</a>
          </Button>
        </div>
      </li>
      <li className="flex items-center gap-2 font-medium text-fg">
        <KeyRound size={16} aria-hidden="true" className="text-fg-3" />
        {t("totp.enrollStep2")}
      </li>
    </ol>
  );
}

export function TotpStep({ enrolled, onDone }: Props) {
  const [paso, setPaso] = useState<Paso>(enrolled ? { kind: "verify" } : { kind: "intro" });
  const [codigo, setCodigo] = useState("");
  const [error, setError] = useState<string>();
  const [ocupado, setOcupado] = useState(false);

  const iniciarAlta = async () => {
    setOcupado(true);
    setError(undefined);
    try {
      const alta = await startTotpEnrollment();
      setPaso({ kind: "enroll", uri: alta.otpauth_uri });
    } catch (e) {
      if (problemStatus(e) === 409) setPaso({ kind: "verify" });
      else setError(t("totp.enrollFailed"));
    } finally {
      setOcupado(false);
    }
  };

  const validar = async () => {
    if (!isCompleteCode(codigo)) return setError(t("totp.incomplete"));
    setOcupado(true);
    try {
      const sesion = await verifyTotp(codigo);
      const codigos = sesion?.recovery_codes ?? [];
      if (codigos.length > 0) setPaso({ kind: "codes", codes: codigos });
      else onDone();
    } catch (e) {
      setError(totpErrorText(e));
    } finally {
      setOcupado(false);
    }
  };

  if (paso.kind === "codes") return <RecoveryCodes codes={paso.codes} onDone={onDone} />;
  if (paso.kind === "intro") {
    return (
      <div className="grid gap-3">
        <p className="text-sm text-fg-2">{t("totp.introHint")}</p>
        {error ? (
          <p role="alert" className="text-sm text-critical-fg">
            {error}
          </p>
        ) : null}
        <Button type="button" disabled={ocupado} onClick={() => void iniciarAlta()}>
          <ShieldCheck size={16} aria-hidden="true" />
          {t("totp.setUp")}
        </Button>
      </div>
    );
  }
  return (
    <form
      noValidate
      className="grid gap-3"
      onSubmit={(e) => {
        e.preventDefault();
        void validar();
      }}
    >
      {paso.kind === "enroll" ? <Enrollment uri={paso.uri} /> : null}
      <CodeField
        value={codigo}
        onChange={setCodigo}
        error={error}
        autoFocus={paso.kind === "verify"}
        disabled={ocupado}
      />
      <Button type="submit" disabled={ocupado}>
        <ShieldCheck size={16} aria-hidden="true" />
        {ocupado ? t("totp.verifying") : t(paso.kind === "enroll" ? "totp.activate" : "totp.confirm")}
      </Button>
    </form>
  );
}
