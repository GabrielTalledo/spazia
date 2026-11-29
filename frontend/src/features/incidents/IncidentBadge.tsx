// Insignia de estado de una incidencia: texto y color, nunca solo color (FE-20, FE-96).
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import type { IncidentStatus } from "./api";
import { STATUS } from "./model";

export function IncidentBadge({ status }: { status: IncidentStatus }) {
  return <Badge tone={STATUS[status].tone}>{t(STATUS[status].key)}</Badge>;
}
