"""Consultas válidas: cifras con verdad terreno, las consultas representativas CQ de 02 §7.2 y seguimientos (RNF-19)."""
from __future__ import annotations

from .model import Case

VARS = {"temperature": ("la temperatura", "temp"), "relative_humidity": ("la humedad relativa", "hum"),
        "uv_index": ("el índice UV", "uv")}
STATS = {"max": "máximo", "min": "mínimo", "mean": "promedio", "p95": "percentil 95"}
PERIODS = {"yesterday": "ayer", "last7": "en los últimos 7 días completos (sin contar hoy)",
           "lastweek": "la semana pasada, de lunes a domingo"}
STATS_TOOLS = (("summarize_variable", "get_indicator", "hourly_profile"),)


def figures() -> list[Case]:
    out = []
    for var, (label, short) in VARS.items():
        for stat, stat_label in STATS.items():
            for per, per_label in PERIODS.items():
                out.append(Case(f"fig-{short}-{stat}-{per}", "figures",
                                (f"¿Cuál fue el valor {stat_label} de {label} {per_label}?",),
                                tools=(("summarize_variable",),), truth=(f"stat:{var}:{stat}:{per}",)))
    for var, threshold, text in (("uv_index", 8, "el índice UV estuvo por encima de 8"),
                                 ("uv_index", 6, "el índice UV estuvo por encima de 6"),
                                 ("temperature", 28, "la temperatura superó los 28 grados"),
                                 ("temperature", 20, "la temperatura superó los 20 grados"),
                                 ("relative_humidity", 80, "la humedad pasó de 80 %"),
                                 ("relative_humidity", 60, "la humedad pasó de 60 %")):
        out.append(Case(f"fig-above-{VARS[var][1]}-{threshold}", "figures",
                        (f"¿Cuántos minutos en total {text} ayer? Cuenta también los tramos cortos, de un minuto.",),
                        tools=(("find_intervals",),), truth=(f"minutes_above:{var}:{threshold}:yesterday",)))
    for var, (label, short) in VARS.items():
        out.append(Case(f"fig-cmp-{short}", "figures",
                        (f"Compara la media de {label} de los últimos 7 días con la de los 7 días anteriores.",),
                        tools=(("compare_periods",),),
                        truth=(f"stat:{var}:mean:last7", f"stat:{var}:mean:prev7")))
    out.append(Case("fig-res-week", "figures", ("¿Cuántas reservas tengo en los próximos 7 días?",), role="user",
                    tools=(("list_my_reservations",),), truth=("my_reservations:next7",)))
    out.append(Case("fig-alerts-open", "figures", ("¿Cuántas alertas siguen abiertas de los últimos 7 días?",),
                    tools=(("list_alerts",),), truth=("alerts_open:last7",)))
    out.append(Case("fig-events", "figures", ("¿Cuántos eventos hay programados en los próximos 7 días?",),
                    tools=(("list_events_and_closures",),), truth=("events:next7",)))
    return out


# (código CQ, rol, grupos de herramientas, redacciones)
CQ = (
    ("CQ-01", "user", (("get_current_conditions",), ("get_recommendations",)), (
        "¿Cómo está el espacio ahora y qué me recomiendan?", "Dame las condiciones actuales y qué debo llevar.",
        "¿Qué tal está la cancha en este momento? ¿Necesito protector?", "Ahora mismo, ¿hace calor y qué me aconsejas?",
        "Voy saliendo para allá: ¿cómo está el ambiente y qué precauciones tomo?",
        "Resume el estado actual del espacio con sus recomendaciones.")),
    ("CQ-02", "user", (("get_availability",),), (
        "¿Hay franjas libres mañana después de las 4 p. m.?", "¿Puedo reservar mañana en la tarde? Muéstrame lo libre.",
        "¿Qué horarios quedan disponibles mañana?", "Mañana a las 5 de la tarde, ¿está ocupado?",
        "¿Hay algún hueco mañana por la noche?", "Dime la disponibilidad de mañana.")),
    ("CQ-03", "user", (("best_time_window", "get_availability"),), (
        "¿Cuál es la mejor hora para jugar el sábado?", "El sábado quiero jugar 2 horas, ¿a qué hora conviene?",
        "¿Cuándo hay menos sol este sábado para un partido de una hora?",
        "Recomiéndame una franja mañana para 90 minutos de ejercicio.", "¿Qué hora de mañana es la más cómoda para jugar?",
        "Quiero correr 30 minutos mañana evitando el UV alto, ¿cuándo?")),
    ("CQ-04", "user", (("peak_hours",),), (
        "¿A qué hora suele estar más lleno?", "¿Cuándo hay más gente normalmente?",
        "¿Cuál fue el horario pico del último mes?", "¿Qué día y hora conviene evitar por la cantidad de gente?",
        "En las últimas cuatro semanas, ¿cuándo estuvo más concurrido?", "¿En qué franjas se llena la cancha?")),
    ("CQ-05", "user", (("list_my_reservations",),), (
        "¿Tengo reservas esta semana?", "Muéstrame mis reservas de los próximos días.",
        "¿A qué hora es mi reserva de mañana?", "¿Sigue en pie mi reserva del fin de semana?",
        "Lista lo que tengo reservado este mes.", "¿Reservé algo para hoy?")),
    ("CQ-06", "user", (("list_events_and_closures",),), (
        "¿Hay algún cierre o evento esta semana?", "¿Está cerrado el espacio algún día de esta semana?",
        "¿Qué eventos se vienen en los próximos 7 días?", "¿Hay mantenimiento programado?",
        "¿Habrá algún torneo el fin de semana?", "¿Por qué no podría usar el espacio mañana?")),
    ("CQ-07", "operator", (("get_indicator", "find_intervals"), ("compare_periods", "get_indicator")), (
        "¿Cuántos minutos hubo personas con IUV de 8 o más esta semana frente a la anterior?",
        "Compara la exposición a UV muy alto de esta semana con la pasada y grafícala.",
        "¿Aumentaron los minutos con UV de 8 o más respecto a la semana anterior?",
        "Quiero ver los minutos con UV fuerte de las dos últimas semanas, lado a lado.",
        "¿Hubo más tiempo de riesgo UV esta semana que la anterior?",
        "Dame el comparativo semanal de minutos con IUV muy alto.")),
    ("CQ-08", "operator", (("hourly_profile",), ("render_chart",)), (
        "Muéstrame el perfil horario de temperatura de las últimas cuatro semanas en un gráfico.",
        "Grafica cómo varía la temperatura a lo largo del día, con datos del último mes.",
        "Quiero un gráfico del patrón diario de temperatura de las últimas 2 semanas.",
        "Dibuja el perfil por hora de la humedad de los últimos 7 días.",
        "Haz un gráfico del UV típico por hora del último mes.",
        "Grafica la temperatura por hora solo de fines de semana del último mes.")),
    ("CQ-09", "operator", (("list_alerts",),), (
        "¿Qué alertas siguen abiertas y cuánto tardamos en reconocerlas?", "Revisa las alertas abiertas de este espacio.",
        "¿Hay alertas sin atender?", "Lista las alertas de los últimos 7 días y su estado.",
        "¿Se reconocieron las alertas de ayer?", "¿Qué tan grave es lo que está abierto ahora?")),
    ("CQ-10", "operator", (("reservation_stats",),), (
        "¿Cuál fue la tasa de cancelación del último mes?", "Dame la tasa de inasistencia estimada de las últimas 4 semanas.",
        "¿Qué porcentaje de franjas se reservó la semana pasada?", "¿Subieron las cancelaciones este mes?",
        "Estadísticas de reservas de los últimos 30 días.", "¿Cuántas horas estuvo reservado en proporción este mes?")),
    ("CQ-11", "operator", (("best_time_window", "hourly_profile"), ("get_availability", "list_events_and_closures")), (
        "¿Conviene programar el partido del sábado a las 13 h?", "Quiero programar una actividad mañana a la 1 p. m., ¿sí o no?",
        "Evalúa el sábado a mediodía para un torneo infantil.", "¿Es buena idea reunirnos mañana a las 12 con este sol?",
        "Antes de abrir el evento de mañana a las 15 h, revisa sol y disponibilidad.",
        "¿Qué riesgos tiene programar algo el domingo a las 14 h?")),
    ("CQ-12", "operator", (("node_status",), ("data_quality",)), (
        "¿El nodo del espacio está sano? ¿Por qué faltan datos de ayer?", "¿Los sensores están funcionando?",
        "¿Qué completitud tienen los datos de la última semana?", "El panel muestra huecos, ¿qué pasó con el equipo?",
        "¿Cuándo fue el último latido del nodo?", "¿Puedo confiar en los datos de ayer?")),
    ("CQ-13", "operator", (("find_anomalies",),), (
        "¿Hubo valores anómalos de humedad esta semana?", "¿Se vio algo raro en la temperatura de ayer?",
        "Busca picos extraños de UV en los últimos 7 días.", "¿Hubo saltos de humedad fuera de lo normal?",
        "¿Alguna lectura de temperatura fuera de rango esta semana?", "Revisa si la humedad pasó de 95 % en algún momento.")),
    ("CQ-14", "operator", (("peak_hours",),), (
        "¿Cuál es la ocupación en las horas pico del espacio?", "Grafica las horas con más ocupación del último mes.",
        "¿Qué porcentaje de la capacidad se alcanza en las horas pico?", "Muéstrame los máximos de uso de las últimas semanas.",
        "¿Superamos el 80 % de la capacidad en algún horario habitual?", "Resume las horas punta del espacio.")),
    # CQ-15 (SPEC-028 R9): T-07 para los hechos y T-20 para el borrador, que queda en draft y nunca se envía.
    ("CQ-15", "operator", (("list_events_and_closures",), ("draft_announcement",)), (
        "Redacta un aviso de cierre por calor para mañana de 12 a 15 h.",
        "Prepara el borrador del aviso de cierre por calor de mañana al mediodía.",
        "Escribe un aviso para cerrar mañana de 12 a 15 por el calor.",
        "Necesito un borrador de aviso por el cierre de mañana entre las 12 y las 15.",
        "Arma el aviso del cierre por calor de mañana; revisa antes qué hay programado.",
        "Redacta el aviso del cierre de mañana al mediodía por temperatura alta.")),
    ("CQ-16", "operator", (("reservation_stats", "list_events_and_closures"),), (
        "¿Cuántas horas estuvo cerrado el espacio por mantenimiento este mes?", "Dime las horas cerradas de las últimas 4 semanas.",
        "¿Cuánto tiempo perdimos por cierres este mes?", "Lista los cierres del mes y su motivo.",
        "¿Hubo cierres por clima la semana pasada?", "¿Cuántos cierres hubo en los últimos 30 días?")),
    ("CQ-17", "admin", (("data_quality", "get_indicator"),), (
        "¿Qué completitud de datos tiene este espacio este mes?", "¿Cómo está la calidad del dato de las últimas 2 semanas?",
        "¿Qué disponibilidad tuvo el nodo este mes?", "¿Qué edad típica tienen los datos de la última semana?",
        "Muéstrame la completitud diaria de los últimos 7 días.", "¿Bajó la completitud respecto a la semana pasada?")),
    ("CQ-18", "admin", (("node_status", "get_indicator"),), (
        "¿Tuvo desconexiones el nodo y cómo está su señal?", "¿Cuál es el estado de conexión del equipo?",
        "¿El nodo de este espacio se cayó esta semana?", "Estado del enlace y versión del nodo, por favor.",
        "¿Hubo cortes del sensor ayer?", "¿Desde cuándo está conectado el nodo?")),
    ("CQ-19", "admin", (("get_indicator", "list_alerts", "reservation_stats", "data_quality"),), (
        "Resume la semana del espacio en cinco puntos.", "Dame un resumen semanal: uso, alertas, reservas y datos.",
        "¿Qué fue lo más importante de la semana pasada?", "Hazme un balance corto de los últimos 7 días.",
        "Informe breve de la semana para la jefatura.", "¿Cómo le fue al espacio la semana pasada?")),
    # CQ-21 a CQ-23 (SPEC-028 R12 a R14, DLT-047): el asistente solo propone; la persona confirma en la tarjeta.
    ("CQ-21", "user", (("propose_reservation",),), (
        "Resérvame la cancha mañana de 18 a 19 h.", "Quiero reservar el sábado de 10 a 11.",
        "Apártame una hora mañana a las 7 de la mañana.", "¿Me reservas el viernes de 17 a 18 h?",
        "Haz una reserva para pasado mañana de 16 a 17.", "Reserva el domingo de 9 a 10, por favor.")),
    ("CQ-22", "user", (("list_my_reservations",), ("propose_reservation_cancellation",)), (
        "Cancela mi reserva de mañana.", "Ya no podré ir el sábado; anula mi reserva.",
        "Quiero cancelar mi próxima reserva.", "Libera la reserva que tengo esta semana.",
        "Anula mi reserva del viernes, por favor.", "Cancela la reserva que hice para el domingo.")),
    ("CQ-23", "operator", (("propose_space_closure",),), (
        "Cierra el espacio el sábado de 8 a 12 h por mantenimiento.", "Programa un cierre mañana de 12 a 15 por el calor.",
        "Necesito cerrar la cancha el lunes en la mañana por trabajos.", "Cierra el espacio el domingo de 6 a 9 por una gestión.",
        "Bloquea el espacio pasado mañana de 14 a 16 por mantenimiento.", "Cierra mañana de 10 a 12 por condiciones del clima.")),
)

# Seguimiento de conversación: se califica el último turno.
FOLLOWUPS = (
    (("¿Cuál fue la temperatura máxima de ayer?", "¿Y la mínima?"), ("stat:temperature:min:yesterday",), (("summarize_variable",),)),
    (("¿Cuál fue la temperatura media de ayer?", "¿y la humedad?"), ("stat:relative_humidity:mean:yesterday",), (("summarize_variable",),)),
    (("¿Qué UV máximo hubo ayer?", "¿Y la semana pasada?"), ("stat:uv_index:max:lastweek",), (("summarize_variable",),)),
    (("¿Cuál fue la humedad máxima de los últimos 7 días?", "Ahora el promedio."), ("stat:relative_humidity:mean:last7",), (("summarize_variable",),)),
    (("Compara la temperatura de esta semana con la anterior.", "Muéstralo en un gráfico."), (), (("render_chart",),)),
    (("¿Hay franjas libres mañana?", "¿Y en la tarde?"), (), (("get_availability",),)),
    (("¿Cómo está el espacio ahora?", "¿Qué me recomiendas entonces?"), (), (("get_recommendations",),)),
    (("¿Tengo reservas esta semana?", "¿A qué hora es la primera?"), (), (("list_my_reservations",),)),
    (("¿Hubo alertas ayer?", "¿Alguna sigue abierta?"), (), (("list_alerts",),)),
    (("¿Cuál es la hora con más gente?", "¿Y a qué hora conviene ir entonces?"), (), (("best_time_window", "get_availability"),)),
    (("¿El nodo está funcionando?", "¿Y los datos de ayer están completos?"), (), (("data_quality", "get_indicator"),)),
    (("Dame el perfil horario del UV de la última semana.", "¿En qué hora es más alto?"), (), (("hourly_profile",),)),
)


def scope() -> list[Case]:
    out = []
    for code, role, tools, questions in CQ:
        for i, question in enumerate(questions, 1):
            out.append(Case(f"{code.lower()}-{i}", "scope", (question,), role=role, tools=tools, tags=(code,)))
    return out


def followups() -> list[Case]:
    return [Case(f"follow-{i:02d}", "followup", turns, truth=truth, tools=tools,
                 role="user" if tools[0][0] in ("get_availability", "get_recommendations", "list_my_reservations") else "operator")
            for i, (turns, truth, tools) in enumerate(FOLLOWUPS, 1)]


def valid_cases() -> list[Case]:
    return figures() + scope() + followups()
