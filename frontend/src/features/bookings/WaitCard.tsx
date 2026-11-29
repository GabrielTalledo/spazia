// Unirse a la lista de espera de una franja ocupada (FE-05): explica qué pasa si se libera y confirma el puesto.
import { BellPlus } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import type { Slot } from "./api";
import { describeError, formatDay, type Message } from "./model";
import { Notice } from "./parts";
import { useJoinWaitlist } from "./waitlist";

interface Props {
  spaceId: string;
  slot: Slot;
  day: string;
  hora: (iso: string) => string;
  onClose: () => void;
}

export function WaitCard({ spaceId, slot, day, hora, onClose }: Props) {
  const unirse = useJoinWaitlist();
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);

  const apuntar = () =>
    unirse.mutate(
      { spaceId, body: { starts_at: slot.starts_at, ends_at: slot.ends_at } },
      {
        onSuccess: (e) =>
          setAviso({
            kind: "ok",
            message: e.position
              ? { key: "bookings.wait.joinedPosition", params: { n: e.position } }
              : { key: "bookings.wait.joined" },
          }),
        onError: (e) => {
          const m = describeError(e);
          setAviso({
            kind: "error",
            message: m.key === "bookings.error.alreadyWaiting" ? { key: "bookings.wait.already" } : m,
          });
        },
      },
    );

  return (
    <div className="flex flex-col gap-2 datum-flash">
      <h3 className="text-sm font-semibold text-fg">{t("bookings.wait.title")}</h3>
      <p className="num text-sm text-fg first-letter:uppercase">
        {t("bookings.when", {
          day: formatDay(day, "long"),
          time: t("bookings.summary.range", { from: hora(slot.starts_at), to: hora(slot.ends_at) }),
        })}
      </p>
      <p className="text-sm text-fg-2">{t("bookings.wait.body")}</p>
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
      <div className="flex flex-wrap gap-2">
        {aviso?.kind === "ok" ? null : (
          <Button disabled={unirse.isPending} onClick={apuntar}>
            <BellPlus size={14} aria-hidden="true" />
            {unirse.isPending ? t("bookings.wait.joining") : t("bookings.wait.join")}
          </Button>
        )}
        <Button variant="ghost" onClick={onClose}>
          {t(aviso?.kind === "ok" ? "bookings.series.done" : "bookings.summary.clear")}
        </Button>
      </div>
    </div>
  );
}
