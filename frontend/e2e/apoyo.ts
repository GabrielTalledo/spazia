// Apoyo común de las pruebas de extremo a extremo: la sesión se intercepta en el borde de la red.
import type { Page } from "@playwright/test";

export type Rol = "user" | "operator" | "admin";

/** Responde /api/v1/me con una sesión del rol pedido, sin núcleo detrás. */
export async function conSesion(page: Page, rol: Rol) {
  await page.route("**/api/v1/me", (ruta) =>
    ruta.fulfill({
      json: {
        user_id: "00000000-0000-4000-8000-000000000001",
        display_name: "Ana Quispe",
        role: rol,
        totp_enabled: false,
      },
    }),
  );
}
