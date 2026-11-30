// Punto de entrada: arranca las preferencias (el guion previo ya fijó los atributos) y monta el enrutador.
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router";
import { AppRoutes } from "./app/router";
import "./backdrops"; // Fondos animados opcionales (FE-206): se retiran con esta línea y su carpeta.
import { t } from "./i18n";
import "./index.css";
import { initPrefs } from "./theme/store";

initPrefs();
document.title = t("app.title");

createRoot(document.getElementById("root") as HTMLElement).render(
  <StrictMode>
    <BrowserRouter>
      <AppRoutes />
    </BrowserRouter>
  </StrictMode>,
);
