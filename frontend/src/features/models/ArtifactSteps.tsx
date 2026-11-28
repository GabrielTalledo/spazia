// Archivo y firma de una versión candidata (SPEC-023 R1 a R3): subida pendiente, verificación en el depósito, descarga del
// manifiesto exacto y registro de la firma hecha fuera de la nube. La clave privada nunca pasa por la interfaz.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Download, FileCheck, KeyRound, Upload } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Campo } from "../audit/parts";
import { Module, Toast } from "../notifications/parts";
import { fetchManifest, setSignature, uploadArtifact, verifyArtifact, type ModelVersion } from "./api";
import { AREA } from "./fields";
import { errorText } from "./format";
import { mkeys } from "./hooks";
import { SIGNATURE_FORMAT, versionName } from "./model";
import type { PendingUpload } from "./RegisterDialog";

type Aviso = { text: string; error?: boolean } | null;

function FileStep({
  version,
  pending,
  onUploaded,
  notify,
}: {
  version: ModelVersion;
  pending?: PendingUpload;
  onUploaded: () => void;
  notify: (a: Aviso) => void;
}) {
  const cliente = useQueryClient();
  const id = version.model_version_id ?? "";
  const refrescar = () => void cliente.invalidateQueries({ queryKey: mkeys.versions });
  const subir = useMutation({
    mutationFn: async (p: PendingUpload) => {
      await uploadArtifact(p.upload, p.file);
      onUploaded();
      return verifyArtifact(id);
    },
    onSuccess: () => notify({ text: t("models.upload.verified") }),
    onError: () => notify({ text: t("models.upload.failed"), error: true }),
    onSettled: refrescar,
  });
  const verificar = useMutation({
    mutationFn: () => verifyArtifact(id),
    onSuccess: () => notify({ text: t("models.upload.verified") }),
    onError: (e) => notify({ text: errorText(e, "models.upload.mismatch"), error: true }),
    onSettled: refrescar,
  });
  return (
    <div className="grid gap-2">
      <h3 className="text-sm font-semibold text-fg">{t("models.upload.step1")}</h3>
      <p className="text-xs text-fg-2">{t("models.upload.verifyHint")}</p>
      <div className="flex flex-wrap gap-2">
        {pending ? (
          <Button variant="outline" disabled={subir.isPending} onClick={() => subir.mutate(pending)}>
            <Upload size={14} aria-hidden="true" />
            {t(subir.isPending ? "models.upload.uploading" : "models.upload.retry")}
          </Button>
        ) : null}
        <Button variant="outline" disabled={verificar.isPending} onClick={() => verificar.mutate()}>
          <FileCheck size={14} aria-hidden="true" />
          {t(verificar.isPending ? "models.upload.verifying" : "models.upload.verify")}
        </Button>
      </div>
    </div>
  );
}

function SignatureStep({ version, notify }: { version: ModelVersion; notify: (a: Aviso) => void }) {
  const cliente = useQueryClient();
  const id = version.model_version_id ?? "";
  const [firma, setFirma] = useState("");
  const [intentado, setIntentado] = useState(false);
  const limpia = firma.replace(/\s+/g, "");
  const error = intentado && !SIGNATURE_FORMAT.test(limpia) ? t("models.signature.format") : undefined;
  const descargar = useMutation({
    mutationFn: () => fetchManifest(id),
    onSuccess: (blob) => {
      const enlace = document.createElement("a");
      enlace.href = URL.createObjectURL(blob);
      enlace.download = `${t("models.manifest.fileName", { name: versionName(version).replace(" ", "-") })}.json`;
      enlace.click();
      URL.revokeObjectURL(enlace.href);
    },
    onError: () => notify({ text: t("models.manifest.failed"), error: true }),
  });
  const guardar = useMutation({
    mutationFn: () => setSignature(id, limpia),
    onSuccess: () => {
      setFirma("");
      setIntentado(false);
      void cliente.invalidateQueries({ queryKey: mkeys.versions });
      notify({ text: t("models.signature.done") });
    },
    onError: (e) => notify({ text: errorText(e, "models.err.approved", "models.signature.invalid"), error: true }),
  });
  return (
    <form
      noValidate
      className="grid gap-2 border-t border-border pt-2"
      onSubmit={(e) => {
        e.preventDefault();
        setIntentado(true);
        if (SIGNATURE_FORMAT.test(limpia)) guardar.mutate();
      }}
    >
      <h3 className="text-sm font-semibold text-fg">{t("models.upload.step2")}</h3>
      {version.signature_status === "valid" ? null : <p className="text-xs text-fg-2">{t("models.manifest.hint")}</p>}
      <Button
        type="button"
        variant="outline"
        className="justify-self-start"
        disabled={descargar.isPending}
        onClick={() => descargar.mutate()}
      >
        <Download size={14} aria-hidden="true" />
        {t("models.manifest.download")}
      </Button>
      {version.signature_status === "valid" ? null : (
        <>
          <Campo id="signature" label={t("models.signature.label")} hint={t("models.signature.hint")} error={error}>
            <textarea
              id="signature"
              rows={2}
              spellCheck={false}
              autoComplete="off"
              value={firma}
              onChange={(e) => setFirma(e.target.value)}
              aria-invalid={Boolean(error)}
              aria-describedby={error ? "signature-err" : "signature-hint"}
              className={AREA}
            />
          </Campo>
          <Button type="submit" className="justify-self-start" disabled={guardar.isPending}>
            <KeyRound size={14} aria-hidden="true" />
            {t(guardar.isPending ? "models.signature.saving" : "models.signature.save")}
          </Button>
        </>
      )}
    </form>
  );
}

export function ArtifactSteps({
  version,
  pending,
  onUploaded,
}: {
  version: ModelVersion;
  pending?: PendingUpload;
  onUploaded: () => void;
}) {
  const [aviso, setAviso] = useState<Aviso>(null);
  return (
    <Module title={t("models.upload.title")} icon={KeyRound}>
      {version.artifact_status === "verified" ? null : (
        <FileStep version={version} pending={pending} onUploaded={onUploaded} notify={setAviso} />
      )}
      <SignatureStep version={version} notify={setAviso} />
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
    </Module>
  );
}
