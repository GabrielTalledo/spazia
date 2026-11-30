// Encuestas de los demás espacios de quien mira: lo publicado o lo que le falta responder (FE-38).
import { useSpaces } from "../../app/useSpaces";
import { t } from "../../i18n";
import { useSurveysBySpace } from "./api";
import { SPACES, useChooseSpace } from "./BySpace";
import { SurveyDigest } from "./Overview";

/** Encuestas que se adelantan de cada espacio; el resto se ve al entrar en él. */
const EACH = 3;

export function OtherSpaces({
  current,
  answering,
  onOpen,
}: {
  current: string;
  answering?: boolean;
  onOpen: (surveyId: string) => void;
}) {
  const { espacios } = useSpaces();
  const choose = useChooseSpace();
  const others = espacios.slice(0, SPACES).filter((s) => s.space_id !== current);
  const pages = useSurveysBySpace(others.map((s) => s.space_id));
  return others.map((space, i) => {
    const items = pages[i]?.data?.items ?? [];
    const shown = answering
      ? items.filter((s) => !s.answered)
      : [...items].sort((a, b) => Number(a.status === "draft") - Number(b.status === "draft"));
    return (
      <SurveyDigest
        key={space.space_id}
        spaceId={space.space_id}
        surveys={shown}
        preview={answering}
        limit={EACH}
        title={t(answering ? "survey.spaces.pendingIn" : "survey.spaces.surveysIn", { space: space.name })}
        onOpen={(surveyId) => {
          choose(space.slug);
          onOpen(surveyId);
        }}
      />
    );
  });
}
