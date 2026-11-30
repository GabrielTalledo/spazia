"use strict";
const token = new URLSearchParams(location.search).get("token") || "";
const SCENARIOS = { normal_day: "Día normal", heat_wave: "Ola de calor", occupancy_peak: "Pico de ocupación", event: "Evento", overcast: "Nublado" };
const FAULTS = { disconnect: "Desconexión", duplicates: "Duplicados", gaps: "Huecos", nulls: "Nulos", clock_skew: "Desfase de reloj", burst: "Ráfaga", sensor_failure: "Falla de sensor" };
const STATES = { connected: "Conectado", disconnected: "Sin conexión" };
const $ = (id) => document.getElementById(id);
const cards = new Map();

function notify(text) { $("aviso").textContent = text; }
function fill(select, options) {
  for (const [value, label] of Object.entries(options)) select.add(new Option(label, value));
}

async function call(path, method, body) {
  const response = await fetch(path, {
    method, headers: { "X-Emulator-Token": token, "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(data.detail || "No se pudo completar la acción.");
  return data;
}
async function act(promise, okText) {
  try { await promise; notify(okText); } catch (error) { notify(error.message); }
}

function card(number) {
  if (cards.has(number)) return cards.get(number);
  const root = document.createElement("article");
  root.className = "card";
  root.innerHTML = '<h3><span class="name"></span><span class="tag">Nodo emulado</span></h3>' +
    '<p>Enlace: <span class="state"></span></p><div class="screen"><canvas width="128" height="64"></canvas>' +
    '<p class="notice" hidden><span class="kind"></span> <span class="ticker"><span></span></span></p></div>' +
    '<p class="lines"></p><p class="beeps">Zumbador: en silencio</p>';
  root.querySelector(".name").textContent = `Nodo ${number}`;
  $("nodes-view").append(root);
  const item = { root, state: root.querySelector(".state"), canvas: root.querySelector("canvas"), lines: root.querySelector(".lines"), screen: root.querySelector(".screen"), notice: root.querySelector(".notice"), beeps: root.querySelector(".beeps"), last: 0 };
  cards.set(number, item);
  $("vacio").hidden = true;
  const option = new Option(`Nodo ${number}`, String(number));
  $("target").add(option);
  return item;
}
function setState(number, state) {
  const item = card(number);
  item.state.textContent = STATES[state] || state;
  item.state.className = `state ${state}`;
}
function draw(item, base64) {
  const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  const context = item.canvas.getContext("2d");
  const image = context.createImageData(128, 64);
  const dark = [10, 10, 10], light = [158, 240, 255];
  for (let x = 0; x < 128; x++) for (let y = 0; y < 64; y++) {
    const on = (bytes[(y >> 3) * 128 + x] >> (y & 7)) & 1;
    const at = (y * 128 + x) * 4, color = on ? light : dark;
    image.data.set([...color, 255], at);
  }
  context.putImageData(image, 0, 0);
}
// Tipo de aviso en pantalla (CAMBIO-017): etiqueta en español y clase de estilo; sin tipo, página normal.
const STYLES = { announcement: "Anuncio", info: "Información", caution: "Precaución", warning: "Advertencia", alert: "Alerta" };
function showStyle(item, style, text) {
  const label = STYLES[style];
  item.screen.className = label ? `screen style-${style}` : "screen";
  item.notice.hidden = !label;
  item.notice.querySelector(".kind").textContent = label || "";
  item.notice.querySelector(".ticker span").textContent = label ? text : "";
}
function show(message) {
  const item = card(message.node);
  draw(item, message.frame);
  const text = message.lines.length ? message.lines.join(" · ") : "Pantalla en blanco";
  showStyle(item, message.style, text);
  const kind = STYLES[message.style] ? `${STYLES[message.style]}: ` : "";
  item.lines.textContent = `Pantalla: ${kind}${text}`;
  item.canvas.setAttribute("role", "img");
  item.canvas.setAttribute("aria-label", `Pantalla del nodo ${message.node}: ${kind}${text}`);
  item.beeps.textContent = message.beeps ? `Zumbador: sonó ${message.beeps} veces` : "Zumbador: en silencio";
}

function connect() {
  const socket = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws?token=${encodeURIComponent(token)}`);
  socket.onmessage = (event) => {
    const message = JSON.parse(event.data);
    if (message.type === "state") setState(message.node, message.state);
    if (message.type === "display") show(message);
  };
  socket.onclose = () => { notify("Se perdió la conexión en vivo; reintentando."); setTimeout(connect, 2000); };
}

function reset() { cards.clear(); $("nodes-view").replaceChildren(); $("target").length = 1; $("vacio").hidden = false; }

$("form-flota").addEventListener("submit", (event) => {
  event.preventDefault();
  reset();
  act(call("/api/fleet", "POST", { nodes: Number($("nodes").value), scenario: $("scenario").value, seed: Number($("seed").value) }), "Flota creada.");
});
$("form-falla").addEventListener("submit", (event) => {
  event.preventDefault();
  const target = $("target").value;
  const body = { kind: $("kind").value, start_s: Number($("start").value), duration_s: Number($("duration").value) };
  if (target) body.node = Number(target);
  act(call("/api/faults", "POST", body), `Falla «${FAULTS[body.kind]}» programada.`);
});
$("speed").addEventListener("input", () => { $("speed-out").textContent = `${$("speed").value}×`; });
$("speed").addEventListener("change", () => act(call("/api/speed", "POST", { factor: Number($("speed").value) }), `Reloj a ${$("speed").value}×.`));
$("scenario-live").addEventListener("change", () => act(call("/api/scenario", "POST", { scenario: $("scenario-live").value }), "Escenario cambiado."));
$("theme").addEventListener("click", () => {
  const dark = document.documentElement.dataset.theme !== "dark";
  document.documentElement.dataset.theme = dark ? "dark" : "light";
  $("theme").setAttribute("aria-pressed", String(dark));
  $("theme").textContent = dark ? "Tema claro" : "Tema oscuro";
});

fill($("scenario"), SCENARIOS);
fill($("scenario-live"), SCENARIOS);
fill($("kind"), FAULTS);
if (window.matchMedia("(prefers-color-scheme: dark)").matches) $("theme").click();
connect();
