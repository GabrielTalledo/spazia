// Reservar con condiciones por variable (CAMBIO-021; FE-01): «Ahora», selector, franja en curso sin reservar y
// horarios sugeridos que seleccionan la franja. axe, 390 px, tema oscuro, términos vetados y consola limpia.
import { expect, test } from "@playwright/test";
import { ESPACIO_ID, conPanel, conSesion } from "./apoyo";
import { capturar, enOscuro, escuchar, revisar } from "./superficies";

/** Miércoles 2 de diciembre de 2026, 10:30 en la zona del espacio (UTC−5). */
const AHORA = new Date("2026-12-02T15:30:00Z");
const lima = (dia: string, h: number) => new Date(`${dia}T${String(h).padStart(2, "0")}:00:00-05:00`).toISOString();

function franja(dia: string, h: number) {
  const uv = h === 16 ? 1 : h < 14 ? 8 : 4;
  const temp = h === 17 ? 19 : 27;
  const nivel = uv >= 6 ? "high" : "low";
  const por = (variable: string, value: number | null, level: string | null) => ({
    variable,
    value,
    level,
    category: null,
    basis: value === null ? "insufficient_data" : "hourly_profile",
  });
  return {
    starts_at: lima(dia, h),
    ends_at: lima(dia, h + 1),
    status: h === 13 ? "reserved" : "free",
    expected_condition: {
      level: nivel,
      basis: "hourly_profile",
      weeks_of_data: 6,
      variables: [por("uv_index", uv, nivel), por("temperature", temp, "low"), por("relative_humidity", null, null)],
    },
  };
}

const vigente = (variable: string, value: number | null, level: string | null) => ({
  variable,
  value,
  level,
  category: null,
  ts: value === null ? null : lima("2026-12-02", 10),
});

for (const width of [390, 1440]) {
  test(`reservar muestra «Ahora», la franja en curso y las sugerencias a ${width} px`, async ({ page }) => {
    const errores = escuchar(page);
    await page.setViewportSize({ width, height: 900 });
    await page.clock.setFixedTime(AHORA);
    await conSesion(page, "user");
    await conPanel(page);
    await page.route("**/api/v1/me/**", (ruta) =>
      /reservations|waitlist|reservation-series|event-registrations/.test(ruta.request().url())
        ? ruta.fulfill({ json: { items: [], next_cursor: null } })
        : ruta.fallback(),
    );
    await page.route(`**/api/v1/spaces/${ESPACIO_ID}/**`, (ruta) => {
      const url = new URL(ruta.request().url());
      if (url.pathname.endsWith("/booking-policy"))
        return ruta.fulfill({
          json: {
            slot_minutes: 60,
            min_minutes: 60,
            max_minutes: 120,
            max_advance_days: 7,
            max_active_per_user: 2,
            cancel_deadline_minutes: 120,
            no_show_release_minutes: 15,
            waitlist_enabled: false,
            check_in_required: false,
          },
        });
      if (url.pathname.endsWith("/closures")) return ruta.fulfill({ json: [] });
      if (url.pathname.endsWith("/availability")) {
        const dia = url.searchParams.get("date") ?? "2026-12-02";
        return ruta.fulfill({
          json: {
            space_id: ESPACIO_ID,
            date: dia,
            slots: Array.from({ length: 10 }, (_, i) => franja(dia, 8 + i)),
            current: [
              vigente("uv_index", 8, "high"),
              vigente("temperature", 27.4, "low"),
              vigente("relative_humidity", null, null),
            ],
          },
        });
      }
      return ruta.fallback();
    });

    await page.goto("/bookings");
    const ahora = page.getByRole("region", { name: "Ahora" });
    await expect(ahora).toContainText("riesgo alto");
    await expect(ahora).toContainText("Sin dato reciente");
    const franjas = page.getByRole("list", { name: "Franjas del día" });
    await expect(franjas.getByRole("listitem").filter({ hasText: "En curso" })).toHaveCount(1);
    await expect(franjas.getByRole("button", { name: /En curso/ })).toHaveCount(0);

    const filtro = page.getByRole("group", { name: "Qué ver en cada franja" });
    await expect(filtro.getByRole("button", { name: "Conjunto" })).toHaveAttribute("aria-pressed", "true");
    await filtro.getByRole("button", { name: "Índice UV" }).click();
    await filtro.getByRole("button", { name: "Humedad" }).click();
    await expect(franjas).toContainText("UV 1 · riesgo bajo");
    await expect(franjas).toContainText("Humedad: faltan datos");

    const sugeridos = page.getByRole("region", { name: "Horarios sugeridos" });
    await sugeridos.getByRole("button", { name: /Menor temperatura/ }).click();
    await expect(franjas.getByRole("button", { pressed: true })).toContainText("17:00");
    await sugeridos.getByRole("button", { name: /Menor UV/ }).click();
    await expect(franjas.getByRole("button", { pressed: true })).toContainText("16:00");

    await revisar(page, errores);
    await capturar(page, `reservar-${width}`);
    await enOscuro(page, errores, `reservar-${width}-oscuro`);
  });
}
