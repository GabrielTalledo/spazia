// Ficha de un activo en hoja lateral (`?asset=`): datos, cambios de estado con confirmación al retirar y sus tareas con
// la fecha de cierre (FE-26, SPEC-030 R2-R4). Base: `DetailSheet` del prototipo (apertura por parámetro y foco devuelto).
import { SearchX } from "lucide-react";
import { useState } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../../components/ui/AlertDialog";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Notice, Tag } from "../bookings/parts";
import type { AssetDetail, AssetStatus } from "./api";
import { AssetForm } from "./AssetForm";
import { AssetTasks } from "./AssetTasks";
import { useAsset, usePatchAsset } from "./hooks";
import { bodyOf, draftOf, formatDay, KIND_KEY, problemKey, STATUS } from "./model";
import { useOpener } from "./useReturnFocus";

interface Props {
  spaceId: string;
  spaceName: string;
  spaceSlug: string;
  assetId: string;
  onClose: () => void;
}

/** Devuelve el foco a la fila o tarjeta que abrió la ficha (la que esté visible según el ancho). */
function focusOpener(assetId: string) {
  const rows = document.querySelectorAll<HTMLElement>(`[data-asset="${CSS.escape(assetId)}"]`);
  [...rows].find((el) => el.getClientRects().length > 0)?.focus();
}

export function AssetSheet({ onClose, ...props }: Props) {
  const query = useAsset(props.spaceId, props.assetId);
  const asset = query.data;
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()}>
      <SheetContent
        className="w-[min(96vw,32rem)]"
        onCloseAutoFocus={(e) => {
          e.preventDefault();
          setTimeout(() => focusOpener(props.assetId));
        }}
      >
        <SheetHeader>
          <SheetTitle className="break-words">{asset?.name ?? t("assets.title")}</SheetTitle>
          <SheetDescription>{t("assets.sheet.description", { space: props.spaceName })}</SheetDescription>
        </SheetHeader>
        {asset ? (
          <Body {...props} asset={asset} />
        ) : query.isError ? (
          <div className="p-(--pad-card)">
            <EmptyState
              icon={SearchX}
              title={t("assets.sheet.error")}
              hint={t("assets.sheet.missing")}
              action={
                <Button variant="outline" onClick={() => void query.refetch()}>
                  {t("state.retry")}
                </Button>
              }
            />
          </div>
        ) : (
          <div aria-hidden="true" className="grid gap-2 p-(--pad-card)">
            <Skeleton className="h-8" />
            <Skeleton className="h-24" />
            <Skeleton className="h-40" />
          </div>
        )}
      </SheetContent>
    </Sheet>
  );
}

function Facts({ asset }: { asset: AssetDetail }) {
  const rows = [
    ["assets.sheet.serial", asset.serial || t("assets.sheet.noSerial")],
    ["assets.sheet.installed", asset.installed_on ? formatDay(asset.installed_on) : t("assets.noDate")],
    ["assets.sheet.location", asset.location_note || t("assets.noLocation")],
  ] as const;
  return (
    <dl className="grid gap-x-4 gap-y-2 rounded-card border border-border bg-surface p-(--pad-card) sm:grid-cols-2">
      {rows.map(([key, value]) => (
        <div key={key} className="min-w-0 last:sm:col-span-2">
          <dt className="text-xs text-fg-2">{t(key)}</dt>
          <dd className="num text-sm break-words text-fg">{value}</dd>
        </div>
      ))}
    </dl>
  );
}

function useStateChange(spaceId: string, assetId: string) {
  const save = usePatchAsset(spaceId, assetId);
  const [saved, setSaved] = useState(false);
  return {
    save,
    saved,
    setSaved,
    change: (status: AssetStatus) => {
      setSaved(false);
      save.mutate({ status }, { onSuccess: () => setSaved(true) });
    },
  };
}

function Actions({
  asset,
  busy,
  onEdit,
  onStatus,
}: {
  asset: AssetDetail;
  busy: boolean;
  onEdit: () => void;
  onStatus: (status: AssetStatus) => void;
}) {
  const [confirming, setConfirming] = useState(false);
  const opener = useOpener();
  const active = asset.status === "active";
  return (
    <div className="flex flex-wrap gap-2">
      <Button variant="outline" onClick={onEdit}>
        {t("assets.sheet.edit")}
      </Button>
      <Button variant="outline" disabled={busy} onClick={() => onStatus(active ? "out_of_service" : "active")}>
        {t(active ? "assets.sheet.outOfService" : "assets.sheet.backInService")}
      </Button>
      {asset.status !== "retired" ? (
        <Button variant="ghost" disabled={busy} onClick={() => (opener.remember(), setConfirming(true))}>
          {t("assets.sheet.retire")}
        </Button>
      ) : null}
      <AlertDialog open={confirming} onOpenChange={setConfirming}>
        <AlertDialogContent onCloseAutoFocus={opener.restore}>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("assets.sheet.retireTitle", { name: asset.name })}</AlertDialogTitle>
            <AlertDialogDescription>{t("assets.sheet.retireBody")}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("assets.sheet.keep")}</AlertDialogCancel>
            <AlertDialogAction onClick={() => onStatus("retired")}>{t("assets.sheet.retireConfirm")}</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}

function Body({ spaceId, spaceSlug, assetId, asset }: Omit<Props, "onClose" | "spaceName"> & { asset: AssetDetail }) {
  const { save, saved, setSaved, change } = useStateChange(spaceId, assetId);
  const [editing, setEditing] = useState(false);
  const close = () => {
    save.reset();
    setEditing(false);
  };
  return (
    <div className="flex flex-col gap-3 p-(--pad-card)">
      <div className="flex flex-wrap items-center gap-2 text-sm text-fg-2">
        <Tag tone={STATUS[asset.status].tone}>{t(STATUS[asset.status].key)}</Tag>
        {t(KIND_KEY[asset.kind])}
      </div>
      {editing ? (
        <AssetForm
          initial={draftOf(asset)}
          busy={save.isPending}
          error={save.error}
          onCancel={close}
          onSubmit={(d) =>
            save.mutate(bodyOf(d), {
              onSuccess: () => {
                close();
                setSaved(true);
              },
            })
          }
        />
      ) : (
        <>
          <Facts asset={asset} />
          <Actions
            asset={asset}
            busy={save.isPending}
            onEdit={() => {
              setSaved(false);
              save.reset();
              setEditing(true);
            }}
            onStatus={change}
          />
          {save.error ? <Notice kind="error" message={{ key: problemKey(save.error) }} /> : null}
        </>
      )}
      {saved ? <Notice kind="ok" message={{ key: "assets.sheet.saved" }} /> : null}
      <AssetTasks tasks={asset.work_items} spaceSlug={spaceSlug} />
    </div>
  );
}
