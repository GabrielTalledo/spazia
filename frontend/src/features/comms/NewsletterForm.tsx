// Redacción y programación de un boletín: contenido, frecuencia, audiencia con alcance previsto y cancelación (FE-31).
// Base: el editor de avisos (`NoticeForm`) y la programación del `JobEditor` del MVP, sin expresiones de calendario.
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Switch } from "../../components/ui/Switch";
import { Textarea } from "../../components/ui/Textarea";
import { t, type Key } from "../../i18n";
import { Toast } from "../notifications/parts";
import { AudienceFields } from "./AudienceFields";
import { ConfirmDialog } from "./ConfirmDialog";
import { focusFirstInvalid } from "./focusInvalid";
import type { Errors } from "./model";
import { newsletterFailure, useNewsletterWrite, type NewsletterWrite } from "./newsletterHooks";
import {
  newsletterBody,
  newsletterDraft,
  validateNewsletter,
  type Newsletter,
  type NewsletterDraft,
} from "./newsletterModel";
import { Box, ONE_LINE } from "./parts";
import { ScheduleFields } from "./ScheduleFields";

const DONE: Record<NewsletterWrite["action"], Key> = {
  create: "news.done.created",
  update: "news.done.saved",
  cancel: "news.done.cancelled",
};

export function NewsletterForm({
  spaceId,
  newsletter,
  onClose,
  onDone,
}: {
  spaceId: string;
  newsletter: Newsletter | null;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const id = useId();
  const [d, setD] = useState(() => newsletterDraft(newsletter));
  const [tried, setTried] = useState(false);
  const [confirm, setConfirm] = useState(false);
  const write = useNewsletterWrite(spaceId);
  const cancelled = newsletter?.status === "cancelled";
  const newsletterId = newsletter?.newsletter_id ?? "";
  const set = (change: Partial<NewsletterDraft>) => setD((x) => ({ ...x, ...change }));

  const run = (w: NewsletterWrite) => write.mutate(w, { onSuccess: () => onDone(t(DONE[w.action])) });
  const errors: Errors = tried ? validateNewsletter(d) : {};
  const submit = () => {
    setTried(true);
    if (Object.keys(validateNewsletter(d)).length) return;
    if (!newsletter) return run({ action: "create", body: newsletterBody(d) });
    run({
      action: "update",
      newsletterId,
      body: { ...newsletterBody(d), expected_version: newsletter.version ?? 0 },
    });
  };

  return (
    <Box title={t(cancelled ? "news.view" : newsletter ? "news.edit" : "news.new")}>
      <form
        noValidate
        className="grid gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
          focusFirstInvalid(e.currentTarget);
        }}
      >
        <fieldset disabled={cancelled} className="grid min-w-0 gap-3">
          <Field id={`${id}-t`} label={t("news.form.title")} error={errors.title && t(errors.title)}>
            <input
              id={`${id}-t`}
              className={ONE_LINE}
              maxLength={120}
              value={d.title}
              aria-invalid={Boolean(errors.title)}
              aria-describedby={`${id}-t-err`}
              onChange={(e) => set({ title: e.target.value })}
            />
          </Field>
          <Field
            id={`${id}-b`}
            label={t("news.form.body")}
            hint={t("news.form.bodyHint")}
            error={errors.body && t(errors.body)}
          >
            <Textarea
              id={`${id}-b`}
              className="min-h-32"
              maxLength={4000}
              value={d.body}
              aria-invalid={Boolean(errors.body)}
              aria-describedby={`${id}-b-hint ${id}-b-err`}
              onChange={(e) => set({ body: e.target.value })}
            />
          </Field>
          <ScheduleFields draft={d} errors={errors} onChange={set} />
          {cancelled ? null : (
            <AudienceFields
              mode="newsletter"
              spaceId={spaceId}
              draft={d}
              errors={errors}
              locked={false}
              onChange={set}
            />
          )}
          <div className="flex items-start justify-between gap-3">
            <div className="min-w-0">
              <p id={`${id}-r`} className="text-sm font-medium text-fg">
                {t("news.form.report")}
              </p>
              <p id={`${id}-rh`} className="text-xs text-fg-2">
                {t("news.form.reportHint")}
              </p>
            </div>
            <Switch
              checked={d.report}
              onCheckedChange={(report) => set({ report })}
              aria-labelledby={`${id}-r`}
              aria-describedby={`${id}-rh`}
              disabled={cancelled}
            />
          </div>
        </fieldset>
        <Toast text={write.error ? t(newsletterFailure(write.error)) : null} error collapse />
        <div className="flex flex-wrap justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("news.form.close")}
          </Button>
          {newsletter && !cancelled ? (
            <Button type="button" variant="outline" disabled={write.isPending} onClick={() => setConfirm(true)}>
              {t("news.form.cancelNews")}
            </Button>
          ) : null}
          {cancelled ? null : (
            <Button type="submit" disabled={write.isPending}>
              {t(newsletter ? "news.form.save" : "news.form.create")}
            </Button>
          )}
        </div>
      </form>
      <ConfirmDialog
        open={confirm}
        heading={t("news.confirm.title")}
        detail={t("news.confirm.hint")}
        back={t("news.confirm.keep")}
        action={t("news.confirm.cancel")}
        onClose={() => setConfirm(false)}
        onConfirm={() => run({ action: "cancel", newsletterId })}
      />
    </Box>
  );
}
