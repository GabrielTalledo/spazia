// Bloques de detalle del análisis; se cargan aparte para que el resumen y los hallazgos lleguen primero.
import { Calendar } from "./Calendar";
import { Decide } from "./DecideBlock";
import { Episodes } from "./Episodes";
import { Exposure } from "./Exposure";
import { Occupancy } from "./Occupancy";
import { Profile } from "./Profile";
import { Relations } from "./Relations";
import { TopDays } from "./TopDays";
import type { SpaceAnalysis } from "./types";
import { Variability } from "./Variability";

export default function Details({ a, previous }: { a: SpaceAnalysis; previous?: SpaceAnalysis }) {
  return (
    <>
      <Episodes a={a} />
      <TopDays a={a} />
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <Calendar a={a} />
        <Exposure a={a} />
      </div>
      <Profile a={a} previous={previous} />
      <Variability a={a} />
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <Occupancy a={a} />
        <Relations a={a} />
      </div>
      <Decide a={a} />
    </>
  );
}
