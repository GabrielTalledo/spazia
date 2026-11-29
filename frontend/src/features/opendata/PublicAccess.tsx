// Descarga y dirección pública de un conjunto publicado (FE-90). Base: el tablero de exportaciones del MVP, sin trabajos.
import { Check, Copy, Download } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Box } from "../comms/parts";
import { Toast } from "../notifications/parts";
import { useDownload } from "./api";
import { downloadRange, rowsUrl, type Dataset } from "./model";

export function PublicAccess({ dataset }: { dataset: Dataset }) {
  const download = useDownload();
  const [copied, setCopied] = useState(false);
  const range = downloadRange(dataset, new Date());
  const address = `${window.location.origin}${rowsUrl(dataset.slug)}?from=${range.from}&to=${range.to}`;
  const copy = () => void navigator.clipboard?.writeText(address).then(() => setCopied(true));
  return (
    <Box title={t("od.public.title")}>
      <p className="text-xs text-fg-2">{t("od.public.hint")}</p>
      <div className="flex flex-wrap gap-2">
        <Button disabled={download.isPending} onClick={() => download.mutate(dataset)}>
          <Download size={14} aria-hidden="true" />
          {t("od.public.download")}
        </Button>
        <Button variant="outline" onClick={copy}>
          {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
          {t("od.public.copy")}
        </Button>
      </div>
      <Toast text={copied ? t("od.public.copied") : null} collapse />
      <Toast text={download.isError ? t("od.public.failed") : null} error collapse />
    </Box>
  );
}
