// Tablero de bienvenida «/» (FE-99): avisos vigentes, condición de los favoritos y próximas reservas en una sola pantalla.
// Base: rejilla de módulos del panel; las próximas reservas adaptan la lista compacta del prototipo (DLT-029).
import { useMe } from "../../app/useSession";
import { registerMessages, t } from "../../i18n";
import { homeMessages } from "../../i18n/es/home";
import { BookingsModule } from "./BookingsModule";
import { FavoritesModule } from "./FavoritesModule";
import { NoticesModule } from "./NoticesModule";

registerMessages(homeMessages);

export default function HomeView() {
  const me = useMe();
  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap)">
      <h1 className="text-title font-semibold text-fg">{t("home.greeting", { name: me.display_name })}</h1>
      <div className="grid items-start gap-(--gap) lg:grid-cols-[minmax(0,2fr)_minmax(300px,1fr)]">
        <div className="grid min-w-0 gap-(--gap)">
          <NoticesModule />
          <FavoritesModule />
        </div>
        <BookingsModule />
      </div>
    </section>
  );
}
