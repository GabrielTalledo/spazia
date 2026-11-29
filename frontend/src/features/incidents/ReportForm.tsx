// Formulario de reporte: espacio, categoría y descripción; sin fotos ni adjuntos (FE-20, SPEC-029 R7, R9).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { problemMessage, statusOf, type Message } from "../board/model";
import { describedBy, Field, Notice } from "../bookings/parts";
import { Box } from "../comms/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { createIncident, type Category } from "./api";
import { CATEGORIES, CATEGORY_KEY, DESCRIPTION, validDescription } from "./model";

type Feedback = { kind: "ok" | "error"; message: Message } | null;

function useReport(onSent: () => void) {
  const qc = useQueryClient();
  const [notice, setNotice] = useState<Feedback>(null);
  const send = useMutation({
    mutationFn: ({ spaceId, ...body }: { spaceId: string; category: Category; description: string }) =>
      createIncident(spaceId, body),
    onMutate: () => setNotice(null),
    onSuccess: () => {
      onSent();
      setNotice({ kind: "ok", message: { key: "incident.form.sent" } });
    },
    onError: (x) =>
      setNotice({
        kind: "error",
        message: statusOf(x) === 429 ? { key: "incident.form.quota" } : problemMessage(x),
      }),
    onSettled: () => void qc.invalidateQueries({ queryKey: ["incidents"] }),
  });
  return { send, notice };
}

export function ReportForm({ spaces, initial }: { spaces: readonly SpaceSummary[]; initial: string }) {
  const [spaceId, setSpaceId] = useState(initial);
  const [category, setCategory] = useState<Category>("infrastructure");
  const [description, setDescription] = useState("");
  const [tried, setTried] = useState(false);
  const { send, notice } = useReport(() => {
    setDescription("");
    setTried(false);
  });
  const invalid = tried && !validDescription(description);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (!validDescription(description)) {
      document.getElementById("ir-text")?.focus();
      return;
    }
    send.mutate({ spaceId, category, description: description.trim() });
  };

  return (
    <Box title={t("incident.form.title")}>
      <form noValidate onSubmit={submit} className="flex flex-col gap-3">
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id="ir-space" label={t("incident.form.space")}>
            <NativeSelect id="ir-space" value={spaceId} onChange={(e) => setSpaceId(e.target.value)}>
              {spaces.map((s) => (
                <option key={s.space_id} value={s.space_id}>
                  {s.name}
                </option>
              ))}
            </NativeSelect>
          </Field>
          <Field id="ir-category" label={t("incident.form.category")}>
            <NativeSelect id="ir-category" value={category} onChange={(e) => setCategory(e.target.value as Category)}>
              {CATEGORIES.map((c) => (
                <option key={c} value={c}>
                  {t(CATEGORY_KEY[c])}
                </option>
              ))}
            </NativeSelect>
          </Field>
        </div>
        <Field
          id="ir-text"
          label={t("incident.form.description")}
          hint={t("incident.form.descriptionHint")}
          error={invalid ? { key: "incident.form.descriptionError" } : null}
        >
          <Textarea
            id="ir-text"
            className="min-h-32"
            maxLength={DESCRIPTION.max}
            value={description}
            aria-invalid={invalid}
            aria-describedby={describedBy("ir-text", true, invalid)}
            onChange={(e) => setDescription(e.target.value)}
          />
        </Field>
        <p className="num -mt-2 self-end text-xs text-fg-2">{t("incident.form.count", { n: description.length })}</p>
        {notice ? <Notice kind={notice.kind} message={notice.message} /> : null}
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="text-xs text-fg-2">{t("incident.form.noPhotos")}</p>
          <Button type="submit" disabled={send.isPending}>
            {t("incident.form.send")}
          </Button>
        </div>
      </form>
    </Box>
  );
}
