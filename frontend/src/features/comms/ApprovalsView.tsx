// Vista «Aprobaciones de envío» (/admin/send-approvals): bandeja por estado y detalle para decidir (FE-34).
// Base: la bandeja de avisos (lista y detalle) con las pestañas del MVP; el prototipo no tenía aprobaciones (DLT-029).
import { Inbox, MailCheck, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/Tabs";
import { registerMessages, t } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { cn } from "../../lib/cn";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Toast } from "../notifications/parts";
import { ApprovalDetail } from "./ApprovalDetail";
import { MasterDetail } from "./MasterDetail";
import { formatInstant } from "./model";
import { MoreButton } from "./MoreButton";
import { useApprovals } from "./newsletterHooks";
import { hoursLeft, type SendApproval } from "./newsletterModel";
import { Box, Rows } from "./parts";

registerMessages(commsMessages);

const STATUSES = ["pending", "approved", "rejected", "expired"] as const;

function Row({ approval, selected, onOpen }: { approval: SendApproval; selected: boolean; onOpen: () => void }) {
  const now = useNow();
  const hours = hoursLeft(approval.requested_at, now);
  const requested = t("appr.requestedBy", {
    name: approval.requested_by_display,
    date: formatInstant(approval.requested_at),
  });
  return (
    <li>
      <button
        type="button"
        aria-current={selected || undefined}
        onClick={onOpen}
        className={cn(
          "grid w-full gap-x-3 rounded-control px-2 py-1.5 text-left transition-colors duration-(--dur-fast) sm:grid-cols-[minmax(0,1fr)_auto]",
          selected ? "bg-accent-soft" : "hover:bg-hover",
        )}
      >
        <span className="truncate text-sm font-medium text-fg">{approval.title}</span>
        <span className="num text-sm font-semibold text-fg sm:text-right">
          {t("appr.people", { count: approval.audience_count })}
        </span>
        <span className="truncate text-xs text-fg-2">
          {`${t(`appr.kind.${approval.subject_kind}`)} · ${requested}`}
        </span>
        {approval.status === "pending" ? (
          <span className={cn("num text-xs sm:text-right", hours < 12 ? "text-warn-fg" : "text-fg-2")}>
            {hours ? t("appr.expiresIn", { hours }) : t("appr.expiresSoon")}
          </span>
        ) : null}
      </button>
    </li>
  );
}

function ListBody({
  list,
  status,
  selected,
  onOpen,
}: {
  list: ReturnType<typeof useApprovals>;
  status: SendApproval["status"];
  selected: string | null;
  onOpen: (approvalId: string) => void;
}) {
  if (list.status === "pending") return <Rows />;
  if (list.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("appr.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void list.refetch()}>{t("state.retry")}</Button>}
      />
    );
  if (!list.items.length)
    return status === "pending" ? (
      <EmptyState icon={MailCheck} title={t("appr.empty.pending")} hint={t("appr.empty.pendingHint")} />
    ) : (
      <p className="py-3 text-sm text-fg-2">{t("appr.empty.other")}</p>
    );
  return (
    <ul className="grid divide-y divide-border">
      {list.items.map((a) => (
        <Row
          key={a.approval_id}
          approval={a}
          selected={a.approval_id === selected}
          onOpen={() => onOpen(a.approval_id)}
        />
      ))}
    </ul>
  );
}

function Tray({ status }: { status: SendApproval["status"] }) {
  const list = useApprovals(status);
  const { espacios } = useSpaces();
  const [open, setOpen] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const current = list.items.find((a) => a.approval_id === open);
  const show = (approvalId: string) => {
    setOpen(approvalId);
    setDone(null);
  };

  return (
    <MasterDetail
      list={
        <Box title={t(`appr.tab.${status}`)}>
          <Toast text={done} collapse />
          <ListBody list={list} status={status} selected={open} onOpen={show} />
          <MoreButton
            more={list.hasNextPage}
            busy={list.isFetchingNextPage}
            onClick={() => void list.fetchNextPage()}
          />
        </Box>
      }
      detailKey={current?.approval_id}
      detail={
        current ? (
          <ApprovalDetail
            approval={current}
            space={espacios.find((e) => e.space_id === current.space_id)}
            onDone={(text) => {
              setOpen(null);
              setDone(text);
            }}
          />
        ) : null
      }
      pick={list.items.length ? { icon: Inbox, title: t("appr.pick"), hint: t("appr.pickHint") } : null}
    />
  );
}

export default function ApprovalsView() {
  return (
    <section className="flex min-w-0 flex-col pb-(--gap) lg:min-h-full">
      <PageHeader title={t("appr.title")} description={t("appr.hint")} />
      <Tabs defaultValue="pending" className="flex-1">
        <TabsList variant="line" aria-label={t("appr.tabs")}>
          {STATUSES.map((s) => (
            <TabsTrigger key={s} value={s}>
              {t(`appr.tab.${s}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        {STATUSES.map((s) => (
          <TabsContent key={s} value={s} className="flex flex-col">
            <Tray status={s} />
          </TabsContent>
        ))}
      </Tabs>
    </section>
  );
}
