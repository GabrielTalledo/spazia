// Alta y edición de un webhook del espacio (SPEC-022 R14, R16, R19): destino https, descripción y eventos suscritos.
// El destino se filtra aquí y lo valida el servidor; al crear, el secreto de firma pasa al diálogo que lo muestra una vez.
import { useQueryClient } from "@tanstack/react-query";
import { Send } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Campo } from "../audit/parts";
import { Dialog } from "../identity/Dialog";
import { TotpCancelled } from "../identity/TotpDialog";
import { CAMPO } from "../models/fields";
import { createWebhook, updateWebhook, type Webhook } from "./api";
import { ikeys } from "./hooks";
import {
  EVENT_KEY,
  SELECTABLE_EVENTS,
  actionError,
  hookBody,
  hookServerError,
  validateHook,
  type HookDraft,
  type HookErrors,
} from "./model";
import { CheckGroup } from "./parts";

const draftOf = (w: Webhook | null): HookDraft =>
  w
    ? { url: w.url, description: w.description ?? "", events: w.event_types.filter((e) => e !== "webhook.ping") }
    : { url: "", description: "", events: ["alert.opened", "alert.closed"] };

interface Props {
  /** Abierto para crear (`"new"`), para editar (el webhook) o cerrado (`null`). */
  target: Webhook | "new" | null;
  space: string;
  run: <T>(accion: () => Promise<T>) => Promise<T>;
  onClose: () => void;
  onSaved: (id: string, secret: string | null) => void;
}

export function HookDialog(props: Props) {
  const clave = props.target === null ? "closed" : props.target === "new" ? "new" : (props.target.webhook_id ?? "edit");
  return <HookForm key={clave} {...props} />;
}

function HookForm({ target, space, run, onClose, onSaved }: Props) {
  const cliente = useQueryClient();
  const editando = target !== null && target !== "new" ? target : null;
  const [draft, setDraft] = useState<HookDraft>(() => draftOf(editando));
  const [intentado, setIntentado] = useState(false);
  const [servidor, setServidor] = useState<HookErrors>({});
  const [fallo, setFallo] = useState<Key | null>(null);
  const [enviando, setEnviando] = useState(false);
  const errores = { ...validateHook(draft), ...servidor };

  const cambiar = (parcial: Partial<HookDraft>) => {
    setDraft((d) => ({ ...d, ...parcial }));
    setServidor({});
  };
  const cerrar = () => {
    if (!enviando) onClose();
  };

  const enviar = async () => {
    setIntentado(true);
    setFallo(null);
    if (Object.keys(validateHook(draft)).length > 0) return;
    setEnviando(true);
    try {
      if (editando) {
        const id = editando.webhook_id ?? "";
        await run(() => updateWebhook(space, id, hookBody(draft, editando.status)));
        onSaved(id, null);
      } else {
        const creado = await run(() => createWebhook(space, hookBody(draft, "active")));
        onSaved(creado.webhook_id ?? "", creado.secret);
      }
      await cliente.invalidateQueries({ queryKey: ikeys.hooks(space) });
    } catch (e) {
      if (e instanceof TotpCancelled) return;
      const campo = hookServerError(e);
      if (campo) setServidor(campo);
      else setFallo(actionError(e));
    } finally {
      setEnviando(false);
    }
  };

  const error = (k: keyof HookErrors) =>
    intentado || servidor[k] ? (errores[k] ? t(errores[k]) : undefined) : undefined;
  return (
    <Dialog
      open={target !== null}
      size="md"
      title={t(editando ? "apiadm.form.editTitle" : "apiadm.form.newTitle")}
      description={t("apiadm.form.hint")}
      onClose={cerrar}
      onSubmit={() => void enviar()}
      footer={
        <>
          <Button type="button" variant="outline" disabled={enviando} onClick={cerrar}>
            {t("apiadm.cancel")}
          </Button>
          <Button type="submit" disabled={enviando}>
            <Send size={14} aria-hidden="true" />
            {t(editando ? "apiadm.form.submitEdit" : "apiadm.form.submitNew")}
          </Button>
        </>
      }
    >
      <div className="grid max-h-[62dvh] gap-3 overflow-y-auto p-0.5">
        <Campo id="hook-url" label={t("apiadm.form.url")} hint={t("apiadm.form.urlHint")} error={error("url")}>
          <input
            id="hook-url"
            type="url"
            inputMode="url"
            value={draft.url}
            maxLength={2048}
            spellCheck={false}
            autoComplete="off"
            onChange={(e) => cambiar({ url: e.target.value })}
            aria-invalid={Boolean(error("url"))}
            aria-describedby={error("url") ? "hook-url-err" : "hook-url-hint"}
            className={`${CAMPO} font-mono text-sm`}
          />
        </Campo>
        <Campo id="hook-desc" label={t("apiadm.form.description")} error={error("description")}>
          <input
            id="hook-desc"
            value={draft.description}
            maxLength={200}
            autoComplete="off"
            onChange={(e) => cambiar({ description: e.target.value })}
            aria-invalid={Boolean(error("description"))}
            aria-describedby={error("description") ? "hook-desc-err" : undefined}
            className={CAMPO}
          />
        </Campo>
        <CheckGroup
          legend={t("apiadm.form.events")}
          columns
          options={SELECTABLE_EVENTS.map((e) => ({ value: e, label: t(EVENT_KEY[e]) }))}
          value={draft.events}
          onChange={(v) => cambiar({ events: v })}
          error={error("events")}
        />
      </div>
      {fallo ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(fallo)}
        </p>
      ) : null}
    </Dialog>
  );
}
