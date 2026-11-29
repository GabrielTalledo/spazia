// Vista «Boletines» (/ops/newsletters): programación periódica del espacio con su historial de envíos (FE-31, FE-34).
// Base: la pestaña «Avisos» (lista y panel lateral); el prototipo no tenía boletines (DLT-029).
import { Mail, MousePointerClick, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { registerMessages, t } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { Toast } from "../notifications/parts";
import { IssueHistory } from "./IssueHistory";
import { MasterDetail } from "./MasterDetail";
import { MoreButton } from "./MoreButton";
import { NewsletterForm } from "./NewsletterForm";
import { useNewsletters } from "./newsletterHooks";
import { NewsletterList } from "./NewsletterList";
import { Box, Rows } from "./parts";
import { SpaceScreen } from "./SpaceScreen";

registerMessages(commsMessages);

function ListBody({
  list,
  selected,
  onOpen,
}: {
  list: ReturnType<typeof useNewsletters>;
  selected?: string;
  onOpen: (newsletterId: string) => void;
}) {
  if (list.status === "pending") return <Rows />;
  if (list.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("news.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void list.refetch()}>{t("state.retry")}</Button>}
      />
    );
  if (!list.items.length) return <EmptyState icon={Mail} title={t("news.empty")} hint={t("news.emptyHint")} />;
  return <NewsletterList items={list.items} selected={selected} onOpen={(n) => onOpen(n.newsletter_id ?? "")} />;
}

function Content({ spaceId }: { spaceId: string }) {
  const list = useNewsletters(spaceId);
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const current = list.items.find((n) => n.newsletter_id === open) ?? null;
  const creating = open === "new";
  const show = (next: string | null) => {
    setOpen(next);
    setDone(null);
  };

  return (
    <MasterDetail
      list={
        <Box
          title={t("news.list")}
          aside={
            <Button onClick={() => show("new")}>
              <Plus size={14} aria-hidden="true" />
              {t("news.new")}
            </Button>
          }
        >
          <Toast text={done} collapse />
          <ListBody list={list} selected={current?.newsletter_id} onOpen={show} />
          <MoreButton
            more={list.hasNextPage}
            busy={list.isFetchingNextPage}
            onClick={() => void list.fetchNextPage()}
          />
        </Box>
      }
      detailKey={open ?? undefined}
      detail={
        creating || current ? (
          <>
            {current?.newsletter_id ? <IssueHistory spaceId={spaceId} newsletterId={current.newsletter_id} /> : null}
            <NewsletterForm
              key={current?.version}
              spaceId={spaceId}
              newsletter={current}
              onClose={() => show(null)}
              onDone={(text) => {
                show(null);
                setDone(text);
              }}
            />
          </>
        ) : null
      }
      pick={list.items.length ? { icon: MousePointerClick, title: t("news.pick"), hint: t("news.pickHint") } : null}
    />
  );
}

export default function NewslettersView() {
  return (
    <SpaceScreen icon={Mail} titleKey="news.title" hintKey="news.hint">
      {(space) => <Content spaceId={space.space_id} />}
    </SpaceScreen>
  );
}
