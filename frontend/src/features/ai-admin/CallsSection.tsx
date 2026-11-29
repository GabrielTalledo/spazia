// Llamadas y bloqueos recientes de la IA (FE-116, R9): tablas de metadatos con filtros y paginación por cursor.
// Base: CallsTable y SecurityPanel del panel de IA del MVP, recreadas con los tokens; ninguna columna muestra texto libre.
import { Download, ListChecks, ShieldAlert, TriangleAlert } from "lucide-react";
import { useMutation } from "@tanstack/react-query";
import { useState, type ReactNode } from "react";
import { ApiError } from "../../api/http";
import { t } from "../../i18n";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { downloadCalls, type BlockLayer, type CallFeature, type CallStatus } from "./api";
import { useBlocks, useCalls } from "./hooks";
import {
  FEATURE_LABEL,
  FEATURES,
  int,
  LAYERS,
  millis,
  money,
  reasonText,
  roleText,
  STATUS_LABEL,
  STATUSES,
  tokensOf,
  when,
} from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
type Range = { from: string; to: string };

function Shell({ label, head, children }: { label: string; head: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={label}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{label}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {head.map((h) => (
              <th key={h} scope="col" className={TH}>
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">{children}</tbody>
      </table>
    </div>
  );
}

const Row = ({ children }: { children: ReactNode }) => (
  <tr className="h-9 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none">
    {children}
  </tr>
);

function Filter<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T | "";
  options: { value: T; label: string }[];
  onChange: (v: T | "") => void;
}) {
  return (
    <label className="flex items-center gap-1.5 text-sm text-fg-2">
      {label}
      <NativeSelect className="w-40" value={value} onChange={(e) => onChange(e.target.value as T | "")}>
        <option value="">{t("aiAdmin.calls.all")}</option>
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
}

function Body({
  status,
  empty,
  retry,
  children,
}: {
  status: string;
  empty: boolean;
  retry: () => void;
  children: ReactNode;
}) {
  if (status === "pending")
    return (
      <div aria-hidden="true" className="grid gap-1">
        {[0, 1, 2].map((i) => (
          <Skeleton key={i} className="h-9" />
        ))}
      </div>
    );
  if (status === "error")
    return (
      <p role="alert" className="flex items-center gap-2 text-sm text-critical-fg">
        <TriangleAlert size={14} aria-hidden="true" />
        {t("aiAdmin.error.title")}
        <Button variant="outline" onClick={retry}>
          {t("aiAdmin.retry")}
        </Button>
      </p>
    );
  return empty ? <p className="text-sm text-fg-2">{children}</p> : <>{children}</>;
}

/** Descarga con enlace temporal de lo que filtra la lista; el rechazo se explica en claro. */
function DownloadCalls({ query }: { query: Parameters<typeof downloadCalls>[0] }) {
  const download = useMutation({
    mutationFn: () => downloadCalls(query),
    onSuccess: ({ blob, name }) => {
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = name;
      document.body.append(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
  });
  const tooLarge = download.error instanceof ApiError && download.error.status === 422;
  return (
    <>
      <Button variant="outline" disabled={download.isPending} onClick={() => download.mutate()}>
        <Download size={14} aria-hidden="true" />
        {t(download.isPending ? "aiAdmin.calls.downloading" : "aiAdmin.calls.download")}
      </Button>
      {download.isError ? (
        <p role="alert" className="basis-full text-sm text-critical-fg">
          {t(tooLarge ? "aiAdmin.calls.tooLarge" : "aiAdmin.calls.downloadError")}
        </p>
      ) : null}
    </>
  );
}

export function CallsSection({ range }: { range: Range }) {
  const [feature, setFeature] = useState<CallFeature | "">("");
  const [status, setStatus] = useState<CallStatus | "">("");
  const q = useCalls(range, feature || undefined, status || undefined);
  const items = q.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <Module
      title={t("aiAdmin.calls.title")}
      hint={t("aiAdmin.calls.hint")}
      icon={ListChecks}
      action={
        <div className="flex flex-wrap gap-2">
          <Filter
            label={t("aiAdmin.calls.feature")}
            value={feature}
            onChange={setFeature}
            options={FEATURES.map((f) => ({ value: f, label: t(FEATURE_LABEL[f]) }))}
          />
          <Filter
            label={t("aiAdmin.calls.status")}
            value={status}
            onChange={setStatus}
            options={STATUSES.map((s) => ({ value: s, label: t(STATUS_LABEL[s].key) }))}
          />
          <DownloadCalls query={{ ...range, feature: feature || undefined, status: status || undefined }} />
        </div>
      }
    >
      <Body status={q.status} empty={items.length === 0} retry={() => void q.refetch()}>
        {items.length === 0 ? (
          t("aiAdmin.calls.empty")
        ) : (
          <Shell
            label={t("aiAdmin.calls.list")}
            head={(["when", "feature", "space", "role", "status", "tools", "tokens", "cost", "latency"] as const).map(
              (c) => t(`aiAdmin.col.${c}`),
            )}
          >
            {items.map((c) => (
              <Row key={c.question_id}>
                <td className={`${TD} num text-fg-2`}>{when(c.created_at)}</td>
                <td className={TD}>{t(FEATURE_LABEL[c.feature])}</td>
                <td className={`${TD} max-w-48 truncate`}>{c.space_name}</td>
                <td className={TD}>{roleText(c.role)}</td>
                <td className={TD}>
                  <Badge tone={STATUS_LABEL[c.status].tone}>{t(STATUS_LABEL[c.status].key)}</Badge>
                </td>
                <td className={`${TD} num`}>{c.tool_calls}</td>
                <td className={`${TD} num`}>{int(tokensOf(c))}</td>
                <td className={`${TD} num`}>{money(c.cost_usd) ?? t("aiAdmin.noData")}</td>
                <td className={`${TD} num`}>{millis(c.latency_ms) ?? t("aiAdmin.noData")}</td>
              </Row>
            ))}
          </Shell>
        )}
      </Body>
      {q.hasNextPage ? (
        <Button variant="outline" disabled={q.isFetchingNextPage} onClick={() => void q.fetchNextPage()}>
          {t("aiAdmin.calls.more")}
        </Button>
      ) : null}
    </Module>
  );
}

export function BlocksSection({ range }: { range: Range }) {
  const [layer, setLayer] = useState<BlockLayer | "">("");
  const q = useBlocks(range, layer || undefined);
  const items = q.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <Module
      title={t("aiAdmin.blocks.title")}
      hint={t("aiAdmin.blocks.hint")}
      icon={ShieldAlert}
      action={
        <Filter
          label={t("aiAdmin.blocks.layer")}
          value={layer}
          onChange={setLayer}
          options={LAYERS.map((l) => ({ value: l, label: t(`aiAdmin.layer.${l}`) }))}
        />
      }
    >
      <Body status={q.status} empty={items.length === 0} retry={() => void q.refetch()}>
        {items.length === 0 ? (
          t("aiAdmin.blocks.empty")
        ) : (
          <Shell
            label={t("aiAdmin.blocks.list")}
            head={(["when", "feature", "space", "role", "layer", "reason"] as const).map((c) => t(`aiAdmin.col.${c}`))}
          >
            {items.map((b, i) => (
              <Row key={`${b.ts}-${i}`}>
                <td className={`${TD} num text-fg-2`}>{when(b.ts)}</td>
                <td className={TD}>{t(FEATURE_LABEL[b.feature])}</td>
                <td className={`${TD} max-w-48 truncate`}>{b.space_name ?? t("aiAdmin.noData")}</td>
                <td className={TD}>{roleText(b.role)}</td>
                <td className={TD}>
                  <Badge tone="warn">{t(`aiAdmin.layer.${b.layer}`)}</Badge>
                </td>
                <td className={TD}>{reasonText(b)}</td>
              </Row>
            ))}
          </Shell>
        )}
      </Body>
      {q.hasNextPage ? (
        <Button variant="outline" disabled={q.isFetchingNextPage} onClick={() => void q.fetchNextPage()}>
          {t("aiAdmin.blocks.more")}
        </Button>
      ) : null}
    </Module>
  );
}
