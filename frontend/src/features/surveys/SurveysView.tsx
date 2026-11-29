// Vista «Encuestas» (/ops/surveys): el equipo del espacio las prepara y revisa; las demás personas responden (FE-38).
import { ClipboardList } from "lucide-react";
import { useMe } from "../../app/useSession";
import { registerMessages } from "../../i18n";
import { commsMessages } from "../../i18n/es/comms";
import { SpaceScreen } from "../comms/SpaceScreen";
import { AnswerSurveys } from "./AnswerSurveys";
import { ManageSurveys } from "./ManageSurveys";

registerMessages(commsMessages);

export default function SurveysView() {
  const { role } = useMe();
  const answering = role === "user";
  return (
    <SpaceScreen icon={ClipboardList} titleKey="survey.title" hintKey={answering ? "survey.hintUser" : "survey.hint"}>
      {(space) => (answering ? <AnswerSurveys spaceId={space.space_id} /> : <ManageSurveys spaceId={space.space_id} />)}
    </SpaceScreen>
  );
}
