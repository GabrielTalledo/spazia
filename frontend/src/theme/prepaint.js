// Guion previo al pintado (SPEC-004 R2): aplica las preferencias guardadas a <html> antes del primer pintado.
// Va en línea en index.html (lo inserta vite.config.ts) y repite la tabla de prefs.ts; una prueba comprueba que coinciden.
(function () {
  var V = {
    mode: ["system", "light", "dark"],
    accent: [
      "spazia",
      "oceano",
      "verde-azulado",
      "tinta",
      "arena",
      "esmeralda",
      "indigo",
      "terracota",
      "violeta",
      "lima",
    ],
    fontBody: [
      "google-sans-flex",
      "public-sans",
      "inter",
      "geist",
      "manrope",
      "jakarta",
      "dm-sans",
      "space-grotesk",
      "sora",
      "outfit",
      "ibm-plex",
      "source-sans",
      "work-sans",
      "lexend",
      "atkinson",
      "system",
    ],
    fontDisplay: [
      "same",
      "google-sans-flex",
      "public-sans",
      "inter",
      "geist",
      "manrope",
      "jakarta",
      "dm-sans",
      "space-grotesk",
      "sora",
      "outfit",
      "ibm-plex",
      "source-sans",
      "work-sans",
      "lexend",
      "atkinson",
      "system",
    ],
    textSize: ["normal", "large", "xlarge"],
    radius: ["sharp", "soft", "round"],
    corner: ["circular", "continuous"],
    density: ["compact", "comfortable", "roomy"],
    depth: ["flat", "soft", "raised"],
    motion: ["reduced", "functional", "expressive"],
    sidebarLayout: ["classic", "floating"],
    contentWidth: ["full", "centered"],
    backdrop: ["none", "subtle"],
  };
  var D = {
    mode: "system",
    accent: "spazia",
    fontBody: "google-sans-flex",
    fontDisplay: "same",
    textSize: "normal",
    radius: "soft",
    corner: "circular",
    density: "compact",
    depth: "flat",
    motion: "functional",
    sidebarLayout: "classic",
    contentWidth: "full",
    backdrop: "none",
  };
  var guardado;
  try {
    guardado = JSON.parse(localStorage.getItem("spazia.prefs.v1") || "{}");
  } catch {
    // Almacenamiento bloqueado o corrupto: rigen los valores por defecto.
  }
  if (!guardado || typeof guardado !== "object") guardado = {};
  var p = {};
  for (var k in D) p[k] = V[k].indexOf(guardado[k]) >= 0 ? guardado[k] : D[k];
  var plegada = typeof guardado.sidebarCollapsed === "boolean" ? guardado.sidebarCollapsed : false;
  var oscuro = window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
  var reducir = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  var r = document.documentElement;
  r.setAttribute("data-mode", p.mode === "system" ? (oscuro ? "dark" : "light") : p.mode);
  r.setAttribute("data-accent", p.accent);
  r.setAttribute("data-font", p.fontBody);
  r.setAttribute("data-font-display", p.fontDisplay === "same" ? p.fontBody : p.fontDisplay);
  r.setAttribute("data-text", p.textSize);
  r.setAttribute("data-radius", p.radius);
  r.setAttribute("data-corner", p.corner);
  r.setAttribute("data-density", p.density);
  r.setAttribute("data-depth", p.depth);
  r.setAttribute("data-motion", reducir ? "reduced" : p.motion);
  r.setAttribute("data-sidebar", p.sidebarLayout);
  r.setAttribute("data-sidebar-state", plegada || window.innerWidth < 1280 ? "collapsed" : "expanded");
  r.setAttribute("data-width", p.contentWidth);
  r.setAttribute("data-backdrop", p.backdrop);
})();
