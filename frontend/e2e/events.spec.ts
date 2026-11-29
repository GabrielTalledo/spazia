// Eventos, calendario, series, lista de espera y sugerencias (LOTE-F5-02; FE-05, FE-07, FE-10, FE-11, FE-13, IND-18):
// la persona mira la agenda, se inscribe, espera un cupo, exporta y repite una reserva; el personal crea eventos y revisa
// inscritos y asistencia. axe, teclado, 390 px, estados de error, términos vetados y consola limpia. El reloj queda fijo.
import { expect, test, type Page, type Route } from "@playwright/test";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";
import { capturar, enOscuro, escuchar, revisar } from "./superficies";

/** Miércoles 2 de diciembre de 2026, 10:00 en la zona del espacio (UTC−5). */
const AHORA = new Date("2026-12-02T15:00:00Z");
const lima = (dia: string, hora: string) => new Date(`${dia}T${hora}:00-05:00`).toISOString();
const id = (n: number) => `55555555-0000-4000-8000-${String(n).padStart(12, "0")}`;

interface Evento {
  event_id: string;
  title: string;
  description?: string;
  starts_at: string;
  ends_at: string;
  is_public: boolean;
  capacity: number | null;
  registration_open: boolean;
  registered_count: number;
  seats_left: number | null;
}

interface Estado {
  eventos: Evento[];
  inscripciones: Record<string, unknown>[];
  espera: Record<string, unknown>[];
  series: Record<string, unknown>[];
  escrituras: { metodo: string; camino: string; cuerpo: Record<string, unknown> | null }[];
  calendarioRoto?: boolean;
}

const TALLER = id(1);
const TORNEO = id(2);
const YOGA = id(3);

function estadoInicial(): Estado {
  const evento = (e: Partial<Evento> & Pick<Evento, "event_id" | "title" | "starts_at" | "ends_at">): Evento => ({
    is_public: true,
    capacity: 20,
    registration_open: true,
    registered_count: 14,
    seats_left: 6,
    ...e,
  });
  return {
    eventos: [
      evento({
        event_id: TALLER,
        title: "Taller de fútbol para niñas y niños",
        description: "Trae ropa cómoda, agua y protector solar.",
        starts_at: lima("2026-12-05", "09:00"),
        ends_at: lima("2026-12-05", "11:00"),
      }),
      evento({
        event_id: TORNEO,
        title: "Torneo relámpago del barrio",
        starts_at: lima("2026-12-03", "18:00"),
        ends_at: lima("2026-12-03", "21:00"),
        capacity: 10,
        registered_count: 10,
        seats_left: 0,
      }),
      evento({
        event_id: YOGA,
        title: "Clase abierta de estiramiento",
        starts_at: lima("2026-11-30", "07:00"),
        ends_at: lima("2026-11-30", "08:00"),
        capacity: null,
        registered_count: 12,
        seats_left: null,
      }),
    ],
    inscripciones: [],
    espera: [],
    series: [],
    escrituras: [],
  };
}

const oferta = () => ({
  waitlist_entry_id: id(40),
  space_id: ESPACIO_ID,
  event_id: null,
  starts_at: lima("2026-12-03", "16:00"),
  ends_at: lima("2026-12-03", "17:00"),
  status: "offered",
  position: null,
  offered_at: new Date(AHORA.getTime() - 5 * 60_000).toISOString(),
  offer_expires_at: new Date(AHORA.getTime() + 25 * 60_000).toISOString(),
  created_at: lima("2026-12-01", "09:00"),
});

const MIA = {
  reservation_id: id(60),
  space_id: ESPACIO_ID,
  space_name: "Cancha Norte",
  status: "confirmed",
  starts_at: lima("2026-12-04", "17:00"),
  ends_at: lima("2026-12-04", "18:00"),
  party_size: 8,
};

function ocurrencia(dia: string, status: string, conflict_code: string | null = null) {
  return {
    occurs_on: dia,
    starts_at: lima(dia, "11:00"),
    ends_at: lima(dia, "12:00"),
    status,
    reservation_id: status === "created" ? id(70) : null,
    conflict_code,
  };
}

const SERIE = {
  series_id: id(80),
  space_id: ESPACIO_ID,
  by_weekday: [3],
  interval_weeks: 1,
  start_time: "11:00",
  duration_minutes: 60,
  first_date: "2026-12-02",
  until_date: "2026-12-30",
  party_size: 1,
  status: "active",
  occurrences: [
    ocurrencia("2026-12-02", "created"),
    ocurrencia("2026-12-09", "conflict", "slot_taken"),
    ocurrencia("2026-12-16", "created"),
    ocurrencia("2026-12-23", "conflict", "outside_hours"),
    ocurrencia("2026-12-30", "pending"),
  ],
};

async function conAgenda(page: Page, rol: Rol, parcial: Partial<Estado> = {}) {
  const estado: Estado = { ...estadoInicial(), ...parcial };
  await page.clock.setFixedTime(AHORA);
  await conSesion(page, rol);
  await conPanel(page);
  const anotar = (ruta: Route) => {
    const r = ruta.request();
    const cuerpo = r.postData() ? (r.postDataJSON() as Record<string, unknown>) : null;
    estado.escrituras.push({ metodo: r.method(), camino: new URL(r.url()).pathname, cuerpo });
    return cuerpo;
  };
  const pagina = (items: unknown[]) => ({ json: { items, next_cursor: null } });

  await page.route("**/api/v1/me/**", async (ruta) => {
    const camino = new URL(ruta.request().url()).pathname.replace("/api/v1/me/", "");
    if (camino === "event-registrations") return ruta.fulfill(pagina(estado.inscripciones));
    if (camino === "waitlist") return ruta.fulfill(pagina(estado.espera));
    if (camino === "reservation-series") return ruta.fulfill(pagina(estado.series));
    if (camino === "reservations") return ruta.fulfill(pagina([MIA]));
    return ruta.fallback();
  });

  await page.route(`**/api/v1/spaces/${ESPACIO_ID}/**`, async (ruta) => {
    const url = new URL(ruta.request().url());
    const camino = url.pathname.replace(`/api/v1/spaces/${ESPACIO_ID}/`, "");
    const metodo = ruta.request().method();
    const desde = Date.parse(url.searchParams.get("from") ?? "");
    const hasta = Date.parse(url.searchParams.get("to") ?? "");
    const enRango = (e: { starts_at: string; ends_at: string }) =>
      Date.parse(e.starts_at) < hasta && Date.parse(e.ends_at) > desde;

    if (camino === "booking-policy")
      return ruta.fulfill({
        json: {
          slot_minutes: 60,
          min_minutes: 60,
          max_minutes: 120,
          max_advance_days: 14,
          max_active_per_user: 4,
          cancel_deadline_minutes: 120,
          no_show_release_minutes: 15,
          waitlist_enabled: true,
          waitlist_offer_minutes: 30,
          check_in_required: false,
        },
      });
    if (camino === "closures") return ruta.fulfill({ json: [] });
    if (camino === "availability") {
      const dia = url.searchParams.get("date") ?? "2026-12-02";
      const slots = Array.from({ length: 12 }, (_, i) => {
        const h = 8 + i;
        return {
          starts_at: lima(dia, `${String(h).padStart(2, "0")}:00`),
          ends_at: lima(dia, `${String(h + 1).padStart(2, "0")}:00`),
          status: h === 13 || h === 18 ? "reserved" : "free",
          expected_condition: null,
        };
      });
      return ruta.fulfill({ json: { space_id: ESPACIO_ID, date: dia, slots } });
    }
    if (camino === "calendar") {
      if (estado.calendarioRoto) return ruta.fulfill({ status: 500, json: { title: "x" } });
      const otra = (dia: string, a: string, b: string) => ({
        kind: "reservation",
        starts_at: lima(dia, a),
        ends_at: lima(dia, b),
        mine: false,
        busy: true,
      });
      const items = [
        otra("2026-12-02", "12:00", "13:00"),
        otra("2026-12-03", "09:00", "10:00"),
        otra("2026-12-03", "09:30", "11:00"),
        otra("2026-12-10", "15:00", "16:00"),
        {
          kind: "reservation",
          starts_at: MIA.starts_at,
          ends_at: MIA.ends_at,
          mine: true,
          busy: true,
          reservation_id: MIA.reservation_id,
        },
        {
          kind: "closure",
          starts_at: lima("2026-12-04", "08:00"),
          ends_at: lima("2026-12-04", "11:00"),
          title: "Mantenimiento del césped",
          mine: false,
          busy: true,
        },
        ...estado.eventos.map((e) => ({
          kind: "event",
          starts_at: e.starts_at,
          ends_at: e.ends_at,
          title: e.title,
          mine: false,
          busy: true,
          event_id: e.event_id,
        })),
      ].filter(enRango);
      return ruta.fulfill({ json: { from: new Date(desde).toISOString(), to: new Date(hasta).toISOString(), items } });
    }
    if (camino === "events") {
      if (metodo === "GET") return ruta.fulfill({ json: estado.eventos.filter(enRango) });
      const cuerpo = anotar(ruta) as unknown as Evento;
      const nuevo = { ...cuerpo, event_id: id(9), registered_count: 0, seats_left: cuerpo.capacity };
      estado.eventos.push(nuevo);
      return ruta.fulfill({ status: 201, json: nuevo });
    }
    const [seccion, eventoId, parte, inscripcionId] = camino.split("/");
    const evento = estado.eventos.find((e) => e.event_id === eventoId);
    if (seccion === "events" && evento && parte === "registrations") {
      if (metodo === "GET")
        return ruta.fulfill(
          pagina(
            ["Lucía Mamani", "José Huamán", "Rosa Flores"].map((display_name, i) => ({
              registration_id: id(90 + i),
              event_id: eventoId,
              status: "registered",
              registered_at: lima("2026-11-25", "10:00"),
              display_name,
            })),
          ),
        );
      anotar(ruta);
      if (inscripcionId) {
        estado.inscripciones = [];
        evento.seats_left = (evento.seats_left ?? 0) + 1;
        return ruta.fulfill({
          json: {
            registration_id: inscripcionId,
            event_id: eventoId,
            status: "cancelled",
            registered_at: lima("2026-12-02", "10:00"),
          },
        });
      }
      const inscripcion = {
        registration_id: id(50),
        event_id: eventoId,
        status: "registered",
        registered_at: AHORA.toISOString(),
      };
      estado.inscripciones = [inscripcion];
      evento.seats_left = (evento.seats_left ?? 1) - 1;
      return ruta.fulfill({ status: 201, json: inscripcion });
    }
    if (seccion === "events" && parte === "attendance")
      return ruta.fulfill({
        json: {
          event_id: eventoId,
          registered_count: 12,
          measured_occupancy: 9,
          ratio: 0.75,
          n_captures: 11,
          status: "measured",
        },
      });
    if (camino === "waitlist") {
      const cuerpo = anotar(ruta);
      const entrada = {
        waitlist_entry_id: id(41),
        space_id: ESPACIO_ID,
        event_id: null,
        starts_at: null,
        ends_at: null,
        ...cuerpo,
        status: "waiting",
        position: 2,
        created_at: AHORA.toISOString(),
      };
      estado.espera = [...estado.espera, entrada];
      return ruta.fulfill({ status: 201, json: entrada });
    }
    if (seccion === "waitlist") {
      anotar(ruta);
      const entrada = estado.espera.find((e) => e.waitlist_entry_id === eventoId);
      estado.espera = estado.espera.filter((e) => e !== entrada);
      return ruta.fulfill({ json: { ...entrada, status: parte === "accept" ? "accepted" : "left" } });
    }
    if (camino === "reservation-series") {
      anotar(ruta);
      estado.series = [SERIE];
      return ruta.fulfill({
        status: 201,
        json: {
          series: SERIE,
          created: SERIE.occurrences.filter((o) => o.status === "created"),
          conflicts: SERIE.occurrences.filter((o) => o.status === "conflict"),
          pending: SERIE.occurrences.filter((o) => o.status === "pending"),
        },
      });
    }
    if (seccion === "reservation-series") {
      anotar(ruta);
      estado.series = [{ ...SERIE, status: "cancelled" }];
      return ruta.fulfill({
        json: {
          series: estado.series[0],
          cancelled: SERIE.occurrences.slice(2),
          kept: [{ occurrence: SERIE.occurrences[0], reason: "cancel_deadline_passed" }],
        },
      });
    }
    if (camino.endsWith("/reschedule-suggestions"))
      return ruta.fulfill({
        json: {
          reason: "ok",
          current_severity: 3,
          items: [
            { starts_at: lima("2026-12-05", "08:00"), ends_at: lima("2026-12-05", "09:00"), expected_severity: 0 },
            { starts_at: lima("2026-12-05", "17:00"), ends_at: lima("2026-12-05", "18:00"), expected_severity: 1 },
          ],
        },
      });
    return ruta.fallback();
  });
  return estado;
}

const escritorio = { width: 1366, height: 768 };
const agenda = (page: Page) => page.getByRole("region", { name: "Calendario", exact: true });
const proximos = (page: Page) => page.getByRole("complementary").filter({ hasText: "Próximos eventos" });

test("la persona mira el mes y la semana, y puede exportar los eventos", async ({ page }) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  await conAgenda(page, "user");
  await page.goto("/events");

  await expect(page.getByRole("heading", { level: 1, name: "Eventos y calendario" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Exportar eventos" })).toHaveAttribute(
    "href",
    `/api/v1/spaces/${ESPACIO_ID}/events.ics`,
  );
  await expect(page.getByRole("button", { name: "Nuevo evento" })).toHaveCount(0);
  const mes = agenda(page).getByRole("grid");
  await expect(mes.getByText("Torneo relámpago del barrio")).toBeVisible();
  await expect(proximos(page).getByText("Cupos llenos")).toBeVisible();
  await expect(proximos(page).getByText("Quedan 6 cupos de 20")).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-mes-1366", 1000);
  await enOscuro(page, errores, "eventos-mes-1366-oscuro", 1000);

  await agenda(page).getByRole("tab", { name: "Semana" }).click();
  await expect(page).toHaveURL(/view=week/);
  await expect(agenda(page).getByText("Mantenimiento del césped")).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-semana-1366", 1500);
  await enOscuro(page, errores, "eventos-semana-1366-oscuro", 1500);

  await page.setViewportSize({ width: 1920, height: 1080 });
  await revisar(page, errores);
  await capturar(page, "eventos-semana-1920", 1500);
});

test("a 390 px hay mes y día, sin desplazamiento horizontal", async ({ page }) => {
  const errores = escuchar(page);
  await conAgenda(page, "user", { espera: [oferta()] });
  await page.goto("/events");

  await expect(agenda(page).getByRole("grid")).toBeVisible();
  await expect(agenda(page).getByRole("tab", { name: "Semana" })).toHaveCount(0);
  await expect(page.getByRole("region", { name: "Se liberó un lugar para ti" })).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-mes-390", 1700);
  await enOscuro(page, errores, "eventos-mes-390-oscuro", 1700);

  await agenda(page).getByRole("tab", { name: "Día" }).click();
  await expect(agenda(page).getByText("Tu reserva").first()).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-dia-390", 1900);
});

test("la rejilla del mes y el detalle se manejan con el teclado y el foco vuelve", async ({ page }) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  await conAgenda(page, "user");
  await page.goto("/events");

  const abrir = proximos(page).getByRole("button", { name: /Taller de fútbol/ });
  await abrir.focus();
  await page.keyboard.press("Enter");
  const hoja = page.getByRole("dialog", { name: "Taller de fútbol para niñas y niños" });
  await expect(hoja).toBeVisible();
  await expect(page).toHaveURL(/event=/);
  await page.keyboard.press("Escape");
  await expect(hoja).toHaveCount(0);
  await expect(abrir).toBeFocused();

  const hoy = agenda(page).locator('[data-day="2026-12-02"]');
  await hoy.focus();
  await page.keyboard.press("ArrowRight");
  await expect(agenda(page).locator('[data-day="2026-12-03"]')).toBeFocused();
  await page.keyboard.press("ArrowDown");
  await expect(agenda(page).locator('[data-day="2026-12-10"]')).toBeFocused();
  await page.keyboard.press("PageDown");
  await expect(agenda(page).locator('[data-day="2027-01-10"]')).toBeFocused();
  await page.keyboard.press("PageUp");
  await expect(agenda(page).locator('[data-day="2026-12-10"]')).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/view=day/);
  await expect(page).toHaveURL(/day=2026-12-10/);
  expect(errores).toEqual([]);
});

test("la persona se inscribe y cancela con confirmación", async ({ page }) => {
  const errores = escuchar(page);
  const estado = await conAgenda(page, "user");
  await page.goto(`/events?event=${TALLER}`);

  const hoja = page.getByRole("dialog", { name: "Taller de fútbol para niñas y niños" });
  await hoja.getByRole("button", { name: "Inscribirme" }).click();
  await expect(hoja.getByText("Tu inscripción quedó registrada.")).toBeVisible();
  await expect(hoja.getByText("Quedan 5 cupos de 20")).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-inscripcion-390", 900);

  await hoja.getByRole("button", { name: "Cancelar inscripción" }).click();
  await expect(hoja.getByText("Tu cupo quedará libre para otra persona.")).toBeVisible();
  await hoja.getByRole("button", { name: "Cancelar inscripción" }).click();
  await expect(hoja.getByText("Cancelaste tu inscripción. El cupo ya quedó libre.")).toBeVisible();
  expect(estado.escrituras.map((e) => e.camino.split("/events/")[1])).toEqual([
    `${TALLER}/registrations`,
    `${TALLER}/registrations/${id(50)}/cancel`,
  ]);
});

test("un evento lleno ofrece la lista de espera y el lugar liberado se acepta antes de que venza", async ({ page }) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  const estado = await conAgenda(page, "user");
  await page.goto("/events");

  await proximos(page)
    .getByRole("button", { name: /Torneo relámpago/ })
    .click();
  const hoja = page.getByRole("dialog", { name: "Torneo relámpago del barrio" });
  await expect(hoja.getByText("Los cupos están llenos. Puedes esperar a que se libere uno.")).toBeVisible();
  await expect(hoja.getByRole("button", { name: "Inscribirme" })).toHaveCount(0);
  await revisar(page, errores);
  await capturar(page, "eventos-lleno-1366", 768);
  await hoja.getByRole("button", { name: "Unirme a la lista de espera" }).click();
  await expect(hoja.getByText("En espera, puesto 2")).toBeVisible();
  expect(estado.escrituras[0].cuerpo).toEqual({ event_id: TORNEO });
  await page.keyboard.press("Escape");

  estado.espera = [oferta()];
  await page.reload();
  const banda = page.getByRole("region", { name: "Se liberó un lugar para ti" });
  await expect(banda.getByText(/Vence en 25 min/)).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "eventos-oferta-1366", 900);
  await banda.getByRole("button", { name: "Aceptar" }).click();
  await expect(page.getByText("Listo, el lugar es tuyo.")).toBeVisible();
  await expect(banda).toHaveCount(0);
  expect(estado.escrituras.at(-1)?.camino).toContain(`/waitlist/${id(40)}/accept`);
});

test("reservar cada semana muestra las fechas hechas, las pendientes y los conflictos con su motivo", async ({
  page,
}) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  const estado = await conAgenda(page, "user");
  await page.goto("/bookings");

  await page
    .getByRole("list", { name: "Franjas del día" })
    .getByRole("button", { name: /^11:00/ })
    .click();
  await page.getByRole("checkbox", { name: "Repetir cada semana" }).check();
  await expect(page.getByText("5 fechas en total.")).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "series-formulario-1366", 1100);
  await page.getByRole("button", { name: "Reservar la serie" }).click();

  await expect(page.getByText("2 fechas no se pudieron reservar")).toBeVisible();
  await expect(page.getByText(/la franja está ocupada/)).toBeVisible();
  await expect(page.getByText(/fuera del horario de atención/)).toBeVisible();
  await expect(page.getByText("1 fecha queda pendiente")).toBeVisible();
  expect(estado.escrituras[0].cuerpo).toMatchObject({
    by_weekday: [3],
    interval_weeks: 1,
    start_time: "11:00",
    duration_minutes: 60,
    first_date: "2026-12-02",
    until_date: "2026-12-30",
  });
  await revisar(page, errores);
  await capturar(page, "series-conflictos-1366", 1100);
  await enOscuro(page, errores, "series-conflictos-1366-oscuro", 1100);
});

test("una franja ocupada permite pedir aviso", async ({ page }) => {
  const errores = escuchar(page);
  const estado = await conAgenda(page, "user");
  await page.goto("/bookings");

  await page.getByRole("button", { name: /^13:00.*Avisarme/ }).click();
  await expect(page.getByRole("heading", { name: "Lista de espera de la franja" })).toBeVisible();
  await page.getByRole("button", { name: "Unirme a la lista de espera" }).click();
  await expect(page.getByText("Estás en la lista de espera en el puesto 2. Te avisaremos si se libera.")).toBeVisible();
  expect(estado.escrituras[0].cuerpo).toEqual({
    starts_at: lima("2026-12-02", "13:00"),
    ends_at: lima("2026-12-02", "14:00"),
  });
  await revisar(page, errores);
  await capturar(page, "espera-franja-390", 2000);
});

test("mis reservas reúne sugerencias, esperas y series que se pueden cancelar", async ({ page }) => {
  const errores = escuchar(page);
  const estado = await conAgenda(page, "user", {
    series: [SERIE],
    espera: [{ ...oferta(), waitlist_entry_id: id(42), status: "waiting", position: 1, offer_expires_at: null }],
  });
  await page.goto("/bookings?tab=mine");

  await expect(page.getByRole("link", { name: "Exportar a mi calendario" })).toHaveAttribute(
    "href",
    "/api/v1/me/reservations.ics",
  );
  await page.getByRole("button", { name: /Mejores horarios/ }).click();
  const sugerencias = page.getByRole("region", { name: "Horarios con mejores condiciones previstas" });
  await expect(sugerencias.getByRole("button", { name: /Ver ese día/ })).toHaveCount(2);
  await expect(sugerencias.getByText("Tu reserva no cambia.", { exact: false })).toBeVisible();
  await page.getByRole("button", { name: "Ver fechas" }).click();
  await expect(page.getByText("Sin reservar")).toHaveCount(2);
  await revisar(page, errores);
  await capturar(page, "sugerencias-390", 2200);
  await enOscuro(page, errores, "sugerencias-390-oscuro", 2200);

  await page.getByRole("button", { name: "Cancelar serie" }).click();
  await page.getByRole("button", { name: "Cancelar serie" }).last().click();
  await expect(page.getByText("Se cancelaron 3 fechas.")).toBeVisible();
  await expect(page.getByText(/pasó el plazo para cancelar/)).toBeVisible();
  await page.getByRole("button", { name: /^Salir de la lista/ }).click();
  await expect(page.getByText("Saliste de la lista de espera.")).toBeVisible();
  expect(estado.escrituras.map((e) => e.camino.split(`${ESPACIO_ID}/`)[1])).toEqual([
    `reservation-series/${id(80)}/cancel`,
    `waitlist/${id(42)}/leave`,
  ]);

  await sugerencias
    .getByRole("button", { name: /Ver ese día/ })
    .first()
    .click();
  await expect(page).toHaveURL(/day=2026-12-05/);
  await expect(page).not.toHaveURL(/tab=/);
});

test("el personal crea un evento y los errores se explican junto a cada campo", async ({ page }) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  const estado = await conAgenda(page, "operator");
  await page.goto("/events");

  const nuevo = page.getByRole("button", { name: "Nuevo evento" });
  await nuevo.click();
  const dialogo = page.getByRole("dialog", { name: "Nuevo evento" });
  await expect(dialogo.getByLabel("Título")).toBeFocused();
  await dialogo.getByLabel("Fin").fill("09:00");
  await dialogo.getByRole("button", { name: "Crear evento" }).click();
  await expect(dialogo.getByText("Escribe un título.")).toBeVisible();
  await expect(dialogo.getByText("El fin debe ser posterior al inicio.")).toBeVisible();
  expect(estado.escrituras).toEqual([]);
  await revisar(page, errores);
  await capturar(page, "eventos-formulario-1366", 900);
  await page.keyboard.press("Escape");
  await expect(nuevo).toBeFocused();

  await nuevo.click();
  await dialogo.getByLabel("Título").fill("Festival de vóley");
  await dialogo.getByLabel("Día").fill("2026-12-12");
  await dialogo.getByLabel("Cupo", { exact: true }).fill("40");
  await dialogo.getByRole("button", { name: "Crear evento" }).click();
  await expect(page.getByRole("dialog", { name: "Festival de vóley" })).toBeVisible();
  expect(estado.escrituras[0].cuerpo).toMatchObject({
    title: "Festival de vóley",
    starts_at: lima("2026-12-12", "10:00"),
    ends_at: lima("2026-12-12", "12:00"),
    capacity: 40,
    is_public: true,
    registration_open: true,
  });
});

test("el personal revisa inscritos y asistencia de un evento terminado", async ({ page }) => {
  await page.setViewportSize(escritorio);
  const errores = escuchar(page);
  await conAgenda(page, "operator");
  await page.goto(`/events?event=${YOGA}`);

  const hoja = page.getByRole("dialog", { name: "Clase abierta de estiramiento" });
  await expect(hoja.getByText("Lucía Mamani")).toBeVisible();
  await expect(hoja.getByRole("heading", { name: "Personas inscritas (3)" })).toBeVisible();
  await expect(hoja.getByText("Calculado con 11 mediciones durante el evento.")).toBeVisible();
  await expect(hoja.getByRole("button", { name: "Editar evento" })).toHaveCount(0);
  await revisar(page, errores);
  await capturar(page, "eventos-asistencia-1366", 768);
  await enOscuro(page, errores, "eventos-asistencia-1366-oscuro", 768);
});

test("si la agenda no carga se explica y se puede reintentar", async ({ page }) => {
  const estado = await conAgenda(page, "user", { calendarioRoto: true });
  await page.goto("/events");
  await expect(agenda(page).getByText("No pudimos cargar los eventos")).toBeVisible({ timeout: 15_000 });
  await capturar(page, "eventos-error-390", 1100);
  estado.calendarioRoto = false;
  await agenda(page).getByRole("button", { name: "Reintentar" }).click();
  await expect(agenda(page).getByRole("grid")).toBeVisible();
});
