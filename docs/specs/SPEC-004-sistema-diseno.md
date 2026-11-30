# SPEC-004 · Sistema de diseño, preferencias de apariencia y mapa de navegación

| Campo | Valor |
|---|---|
| **Fase** | F0 |
| **Estado** | borrador |
| **FE** | FE-95 (tokens y preajustes; la persistencia en el perfil se construye en F2), FE-96 (catálogo único de textos, solo su regla de contenido; repuesta por SD-14, DLT-004 y DLT-019); el mapa §2.9 cubre las 109 FE con fase, incluidas FE-26, FE-41, FE-62, FE-89 y FE-96 |
| **RF** | ninguno |
| **RNF** | RNF-17 (presupuesto de paquete), RNF-18 (WCAG 2.2 AA) |
| **D** | D-25 (idioma por capa) |
| **INV** | INV-03 (valor sin dato se muestra «sin dato», nunca 0) |
| **PV/CP** | PV-11 (OC-03), CP-31 (accesibilidad en todas las rutas) |
| **SD** | SD-01 (mapa de navegación por rol) |
| **Deltas activos** | DLT-021, DLT-017 (matriz de roles; rige §2.9), DLT-019 (criterios de FE-96, FE-41, FE-26, FE-62, FE-89) y DLT-022 (pruebas de duración moderada: reloj acelerado y datos sintéticos), todos aceptados |
| **Fuentes leídas íntegras** | 06 §8 (con las reglas de `politicas/interfaz.md`); 02 §3.1 y §3.2 (roles y matriz), 02 FE-95 con DLT-021; SD-01 de `SUPLEMENTOS_DOC.md`; `referencia_visual.md`; `rutas_por_area.md` §2; `prefs.ts` y `nav.ts` de `feat/panel-moderno` (`git show`) |

Marcas: [SUPUESTO] sin respaldo del diseño; «Pregunta abierta:» para el tesista. Las cifras de contraste son CALCULADAS con la fórmula de luminancia relativa de WCAG 2.2; las de altura son ESTIMADAS hasta F2.

## 1. Requisitos

**Historias por rol.**
- Como `user`, quiero ver la condición del espacio, su ocupación y mis reservas sin desplazarme, en el equipo que tenga, con el aspecto que me resulte cómodo.
- Como `operator`, quiero eventos y alertas en filas compactas, con detalle lateral y el espacio de cada una a la vista, para atender más en menos pantalla.
- Como `admin`, quiero la misma base visual en las vistas de administración y una consola de dispositivos que distinga el «Nodo emulado», para operar sin ambigüedad.
- Las tres personas quieren elegir modo, acento, fuentes, tamaño, radio, esquina, densidad, profundidad, movimiento, barra lateral, ancho y formatos de hora y fecha, y recuperarlos al ingresar desde otro equipo.

**Requisitos.**
- **R1.** Cuando se aplica una preferencia de FE-95, el sistema debe cambiar todas las vistas, gráficos y el mapa sin recargar, solo reasignando variables de diseño.
- **R2.** Cuando una persona abre la aplicación, el sistema debe aplicar sus preferencias guardadas en el navegador antes del primer pintado (sin parpadeo de tema, fuente ni densidad).
- **R3.** Cuando no hay preferencias guardadas, el sistema debe aplicar el preajuste «Spazia»; cuando se elige «Clásico», debe aplicar todos sus valores de §2.4 de una vez.
- **R4.** Cuando se combina cualquier preferencia con otra, el sistema debe mantener los colores semánticos, las escalas OMS y NWS, el contraste WCAG 2.2 AA, los objetivos de 24 × 24 px y la regla de `prefers-reduced-motion`.
- **R5.** Cuando el sistema operativo pide reducir el movimiento, el sistema debe aplicar movimiento «reducido» aunque la preferencia sea «expresivo».
- **R6.** Cuando una fuente distinta de la predeterminada se elige, el sistema debe cargarla en ese momento; la predeterminada es la única que viaja en el paquete inicial.
- **R7.** Cuando una persona navega, el sistema debe mostrar solo las entradas de menú que su rol puede usar (§2.9) y tratar toda ruta no permitida como inexistente en la interfaz (la autorización real es del servidor).
- **R8.** Cuando una ruta aún no se construyó, el sistema debe ocultarla del menú y, si se abre por URL, mostrar un estado vacío claro, sin rótulos de prueba ni de fase.
- **R9.** Cuando el paquete inicial de la ruta de ingreso supera el presupuesto de §2.12, la CI debe fallar.
- **R10.** Cuando una vista se construye, debe usar solo tokens de este documento; ningún componente fija colores, radios, duraciones ni tamaños.
- **R11.** Cuando se abre el Panel de un espacio con la densidad por defecto, el sistema debe mostrar el contenido principal sin desplazamiento vertical a 1366 × 768 y 1920 × 1080 (06 §8, criterio 1).
- **R12.** Cuando una persona ingresa desde otro equipo, el sistema debe aplicar las preferencias guardadas en su perfil (FE-95; se construye y se prueba en F2).

Trazabilidad: R1 a R6 → FE-95 y DLT-021; R7 y R8 → SD-01 y DLT-017; R9 → RNF-17; R10 → FE-96 y SD-01; R4 → RNF-18; R11 → 06 §8 y PV-11 (OC-03); R12 → FE-95.

**Criterios de aceptación.**
- **R1.** Dado el panel abierto, cuando se cambian acento, radio y densidad, entonces los atributos de `<html>` cambian y las medidas de pantalla se actualizan sin recarga (prueba de preferencias, `T-PREF`).
- **R2.** Dado un valor guardado, cuando se carga la página con la red lenta, entonces la primera captura ya tiene el modo, la fuente y la densidad elegidos (CLS de la carga ≤ 0,1).
- **R3.** Dado un perfil nuevo, cuando se abre la aplicación, entonces los 16 valores de «Spazia» de §2.4 están activos; al elegir «Clásico» pasan a los de su columna.
- **R4.** Dado el producto cartesiano reducido (modo × 10 acentos × 3 densidades × 3 radios × 3 profundidades), cuando axe corre sobre el esqueleto, entonces hay 0 violaciones graves o críticas y el contraste de §2.6 se recalcula en 0 fallas.
- **R5.** Dado movimiento «expresivo» y `prefers-reduced-motion: reduce`, cuando se abre un menú, entonces la duración medida es 0 ms.
- **R6.** Dado el paquete inicial, cuando se inspecciona la red, entonces solo se descarga el archivo de la fuente predeterminada.
- **R7 y R8.** Dado cada rol, cuando se recorre el menú, entonces coincide con la tabla de §2.9; una ruta no construida muestra el estado vacío.
- **R9.** Dado un total inicial JS + CSS de 141 kB gzip, cuando corre el paso de presupuesto, entonces falla; con 139 kB (y JS ≤ 120 kB, CSS ≤ 20 kB, fuente ≤ 51 kB, DLT-051), pasa. Un solo recurso sobre su tope también falla.
- **R10.** Dado el código de `frontend/src`, cuando corre el control de tokens, entonces no hay literales de color, radio ni duración fuera de la hoja de tokens.
- **R11.** Dado el Panel con datos de un espacio y con alerta abierta, cuando se mide `document.documentElement.scrollHeight` con la densidad `compact` a 1366 × 768 y 1920 × 1080, entonces es ≤ la altura de la ventana (0 px de desplazamiento vertical) y a 390 px el desplazamiento horizontal es 0; la estimación de 712/752 px de §2.10 queda sustituida por la medida. La prueba usa datos sintéticos del emulador (DLT-022) y su cifra es MEDIDO (datos sintéticos).
- **R12 (F2).** Dado un perfil con preferencias guardadas en el servidor, cuando la misma persona ingresa en un navegador sin `localStorage`, entonces la primera pintura ya tiene sus 16 valores (modo, acento, fuentes, tamaño, radio, esquina, densidad, profundidad, movimiento, barra, ancho, formatos, fondo y preajuste); prueba E2E de F2 con dos contextos de navegador. Hasta F2 solo rige el almacenamiento local (§2.3).

**Fuera de alcance.** La persistencia de las preferencias en el perfil (módulo `identity`, F2, FE-95); el contenido y las pruebas de cada vista (sus SPEC en F1 a F5); el catálogo de textos (FE-96, lote F0-06); la forma de la CSP del *script* previo al pintado (la fija `dev-infra`).

## 2. Diseño

### 2.1 Principios y revisión contra los clichés del panel por defecto

| Cliché del panel genérico | Corrección en Spazia |
|---|---|
| Tarjetas de cifra grande con icono de color y píldora de variación | Fila de condiciones: valor, unidad, edad y mini gráfico en una celda de 96 px; el color solo marca categoría oficial o estado |
| Degradados, vidrio, fondos animados o con halos | Ninguno por defecto; fondo blanco plano. El fondo sutil de «Clásico» y los fondos de FE-206 (§2.4.1) son optativos |
| Barra lateral oscura azul marino | Barra del mismo lienzo, separada por borde de 1 px; el acento solo marca la entrada activa |
| Acento morado o azul eléctrico con sombras de color | Acento de Spazia en azul cobalto sobrio (6,09:1), sin sombras de color |
| Tarjetas idénticas con `rounded-2xl` y sombra grande | Módulos de tamaños distintos según el dato; radio de 6 px; sin sombra |
| Contadores en 0 y gráficos de anillo para todo | Tablas y filas; anillo solo para la ocupación sobre su aforo |
| Ilustraciones o emojis en estados vacíos | Icono lineal de 16 px, texto de una frase y la acción que resuelve |
| Microrrótulos en mayúsculas sobre cada título | Títulos en minúscula normal; sin rótulos auxiliares |
| Cargas con destello animado | Bloques fijos con el tamaño final; pulso suave solo en movimiento «expresivo» |

Un elemento memorable por vista, con dato propio: Panel, la **franja del día** (barra de 24 px del horario activo coloreada por categoría oficial de IUV, con marca de «ahora» y mejor franja); Mapa, el polígono teñido por categoría; Reservas, la disponibilidad por franja con la condición esperada; Alertas, la duración de cada episodio como barra mínima en la fila.

### 2.2 Arquitectura de los tokens

Tres capas, todas variables CSS (Tailwind 4 las expone con `@theme`; shadcn/ui las consume con sus nombres):
1. **Primitivos** (`--p-*`): paletas y escalas crudas; solo la hoja de tokens las nombra.
2. **Semánticos** (`--bg`, `--fg`, `--accent`, `--ok`, ...): lo que usan los componentes; cambian con los atributos de `<html>`.
3. **De componente** (`--row-h`, `--control-h`, ...): derivados de densidad, radio y profundidad.

Atributos en `<html>` (los fija el *script* previo al pintado y la tienda de preferencias): `data-mode` (`light`/`dark`), `data-accent`, `data-font`, `data-font-display`, `data-text`, `data-radius`, `data-corner`, `data-density`, `data-depth`, `data-motion`, `data-sidebar`, `data-sidebar-state`, `data-width`, `data-backdrop`. Las fechas y horas no son atributos: las lee la capa de formato.

Correspondencia con shadcn/ui: `--background`=`--bg`; `--card` y `--popover`=`--surface`/`--raised`; `--primary`=`--accent`; `--primary-foreground`=`--on-accent`; `--muted`=`--sunken`; `--muted-foreground`=`--fg-3`; `--accent` de shadcn (hover)=`--hover`; `--destructive`=`--critical`; `--border`=`--border`; `--input`=`--border-strong`; `--ring`=`--focus`; `--radius`=`--radius-card`.

Gráficos y mapa leen los mismos valores con `getComputedStyle` y se vuelven a pintar al recibir el evento `spazia:prefs`; el mapa cambia de estilo claro u oscuro con `data-mode`.

### 2.3 Preferencias (FE-95, DLT-021)

| Preferencia (clave) | Valores | Atributo |
|---|---|---|
| `mode` | `system` (defecto), `light`, `dark` | `data-mode` resuelto |
| `accent` | `spazia` (defecto), `oceano`, `verde-azulado`, `tinta`, `arena`, `esmeralda`, `indigo`, `terracota`, `violeta`, `lima` | `data-accent` |
| `fontBody` | `google-sans-flex` (defecto), `public-sans`, `inter`, `geist`, `manrope`, `jakarta`, `dm-sans`, `space-grotesk`, `sora`, `outfit`, `ibm-plex`, `source-sans`, `work-sans`, `lexend`, `atkinson`, `system` | `data-font` |
| `fontDisplay` | `same` (defecto) o cualquiera de `fontBody` | `data-font-display` |
| `textSize` | `normal` 14 px (defecto), `large` 16 px, `xlarge` 18 px | `data-text` |
| `radius` | `sharp`, `soft` (defecto), `round` | `data-radius` |
| `corner` | `circular` (defecto), `continuous` (con respaldo circular) | `data-corner` |
| `density` | `compact` (defecto), `comfortable`, `roomy` | `data-density` |
| `depth` | `flat` (defecto), `soft`, `raised` | `data-depth` |
| `motion` | `reduced`, `functional` (defecto), `expressive` | `data-motion` |
| `sidebarLayout` | `classic` (defecto), `floating` | `data-sidebar` |
| `sidebarCollapsed` | `false` (defecto; en < 1280 px parte plegada), `true` | `data-sidebar-state` |
| `contentWidth` | `full` (defecto), `centered` (máximo 1440 px) | `data-width` |
| `hourFormat` | `24h` (defecto), `12h` | capa de formato |
| `dateFormat` | `numeric` 25/11/2026 (defecto), `short` 25 nov 2026, `long` 25 de noviembre de 2026 | capa de formato |
| `backdrop` | `none` (defecto), `subtle` (estático) y los animados opcionales `nodes`, `contours`, `halos`, `daylight` (§2.4.1) | `data-backdrop` |
| `preset` | `spazia` (defecto), `classic`, `custom` (cuando se cambia algo suelto) | — |

Decisión: la lista de fuentes del cuerpo cambia respecto de las doce del MVP: se conservan Inter, Geist, Manrope, Plus Jakarta Sans, DM Sans, Work Sans y Lexend; se retiran Space Grotesk, Sora y Outfit (display geométricas de baja legibilidad en cifras pequeñas); entran IBM Plex Sans, Source Sans 3 y Atkinson Hyperlegible (esta última, por accesibilidad). Motivo: FE-95 pide accesibilidad y las tres retiradas no admiten dígitos tabulares fiables [SUPUESTO: a verificar en el esqueleto].

Cambio (CAMBIO-013, DLT-051): vuelven Space Grotesk, Sora y Outfit y entra Google Sans Flex como predeterminada, sin retirar ninguna; las cuatro traen la función `tnum` (MEDIDO en sus tablas con fontTools). Sustituye la decisión anterior en lo que la contradiga. El selector ofrece combinaciones recomendadas de títulos y texto.

Almacenamiento: clave `spazia.prefs.v1` en `localStorage` (versionada, validación por campo con retorno al valor por defecto, tolerante a bloqueo, sincronizada entre pestañas con `storage`); el perfil del servidor es la fuente al ingresar (F2). Los campos nuevos son aditivos.

### 2.4 Preajustes completos

| Preferencia | «Spazia» (defecto) | «Clásico» |
|---|---|---|
| `mode` | system | system |
| `accent` | spazia (cobalto) | oceano (el «Red IoT» del MVP) |
| `fontBody` / `fontDisplay` | google-sans-flex / same | google-sans-flex / same |
| `textSize` | normal (14 px) | large (16 px, como el cuerpo de 16 px del MVP) |
| `radius` | soft (tarjeta 6 px) | round (tarjeta 20 px) |
| `corner` | circular | circular |
| `density` | compact | comfortable |
| `depth` | flat | soft |
| `motion` | functional | expressive |
| `sidebarLayout` / `sidebarCollapsed` | classic / false | classic / false |
| `contentWidth` | full | full |
| `hourFormat` / `dateFormat` | 24h / numeric | 24h / numeric |
| `backdrop` | none | subtle |

Decisión: «Clásico» usa movimiento expresivo y fondo sutil estático porque reproduce el panel moderno del MVP; ningún preajuste activa fondos animados, halos ni retícula (en el MVP ensanchaban el documento de 0 a 324 px, MEDIDO en D-M70); los fondos de FE-206 se eligen aparte (§2.4.1). Motivo: DLT-021 y DLT-051. Las cifras de tarjeta de «Clásico» salen de la escala de §2.5.2 (≈ 25 px con 16 px de base); los 30 px del MVP no se reproducen. Motivo: el criterio 5 de 06 §8 limita las cifras a 24 px por defecto y la escala es única.

#### 2.4.1 Fondos animados y primera carga (FE-206, DLT-051)

- **Fondos.** Red de nodos (adaptado del prototipo), curvas de nivel (adaptado de *Topography* de React Bits), halos de cielo y ciclo del día (solo CSS; el tono sigue la hora local). Usan el acento elegido y van detrás del contenido, con opacidad que mantiene el contraste AA.
- **Costo.** El código de dibujo y sus estilos se descargan solo al activar un fondo y quedan fuera del paquete inicial; el registro y las miniaturas quietas de Apariencia son trazos mínimos que sí van en él.
- **Quietud.** Con `prefers-reduced-motion` o movimiento «reducido» se pinta un fotograma fijo; con la pestaña oculta se detiene. La capa es fija y recorta su contenido: 0 px de desplazamiento horizontal.
- **Retirada.** Viven en `frontend/src/backdrops/` con un solo registro (`index.ts`); se retiran borrando la carpeta y la línea `import "./backdrops"` de `main.tsx`. Los valores guardados caen a `none`.
- **Primera carga.** `index.html` muestra el nombre Spazia con una barra breve, sin estilos en línea (`theme/splash.css`), quieta con movimiento reducido; React la reemplaza sin esperas.

### 2.5 Tokens y valores

#### 2.5.1 Color neutro y de superficie (contraste calculado)

| Token | Claro | Oscuro | Uso y contraste |
|---|---|---|---|
| `--bg` | #FFFFFF | #1A1B1E | lienzo |
| `--surface` | #FFFFFF | #202225 | tarjeta, panel con borde de 1 px |
| `--sunken` | #F4F5F7 | #151618 | cabeceras de tabla, pistas de controles |
| `--raised` | #FFFFFF | #26282C | menús, diálogos, paneles laterales |
| `--hover` | #EEF0F3 | #2C2E33 | fila o botón bajo el cursor |
| `--border` | #E3E6EA | #34373C | divisores; decorativo, exento de 1.4.11 |
| `--border-strong` | #7F858F | #7C828C | borde de campos y controles: claro 3,71 sobre blanco, 3,40 sobre `--sunken` y 3,25 sobre `--hover`; oscuro 4,12 sobre `--surface`, 4,68 sobre `--sunken` y 3,51 sobre `--hover` (≥ 3:1) |
| `--fg` | #16181D | #ECEDEF | texto principal: 17,76 sobre blanco; 14,70 sobre `--bg` oscuro |
| `--fg-2` | #4A515B | #BDC1C8 | texto secundario: 8,02 / 8,83 sobre superficie |
| `--fg-3` | #5C636E | #A2A7B0 | texto auxiliar, edades: 6,06 sobre blanco y 5,56 sobre `--sunken`; 6,60 sobre superficie oscura y 7,49 sobre `--sunken` |
| `--placeholder` | #666C76 | #9298A2 | claro 5,29 sobre blanco, 4,85 sobre `--sunken` y 4,63 sobre `--hover`; oscuro 5,49 sobre `--surface`, 6,24 sobre `--sunken` y 4,68 sobre `--hover` (el valor anterior daba 4,30 sobre `--hover`) |
| `--disabled-fg` | #9AA0AA | #6A6F78 | exento (componente desactivado); nunca el único indicio |
| `--focus` | #16181D | #ECEDEF | anillo de 2 px con separación de 2 px: 17,76 y 13,61 sobre superficie |
| `--cat-edge` | #4A515B | #BDC1C8 | contorno de 1 px de rellenos de categoría: 8,02 y 8,83 |
| `--scrim` | rgb(10 11 13 / 0,5) | rgb(0 0 0 / 0,6) | fondo de diálogos |

Regla: el modo oscuro se construye por niveles de superficie (`--sunken` < `--bg` < `--surface` < `--raised` < `--hover`), neutros sin tinte y sin negro puro; nada de «casi negro teñido».

#### 2.5.2 Acento (10; valor por modo y contraste)

El acento no afecta a lo semántico. En claro, `--accent` se usa para texto, enlaces y rellenos con `--on-accent` #FFFFFF; en oscuro, con `--on-accent` #111214. `--accent-soft` es la tinta de selección (10 % claro, 14 % oscuro sobre la superficie). `--accent-hover` mezcla 15 % negro en claro y 12 % blanco en oscuro.

| Id | Etiqueta | Claro `--accent` | Sobre blanco | Claro `--accent-soft` | Acento sobre soft | Oscuro `--accent` | Sobre `--raised` | Oscuro `--accent-soft` | Acento sobre soft | Texto sobre acento (claro / oscuro) |
|---|---|---|---|---|---|---|---|---|---|---|
| spazia | Spazia | #1F5FBF | 6,09 | #E9EFF9 | 5,27 | #7DA2DA | 5,66 | #2D343E | 4,82 | 6,09 / 7,19 |
| oceano | Océano | #0A72A8 | 5,27 | #E6F1F6 | 4,59 | #60A9CF | 5,68 | #29353D | 4,83 | 5,27 / 7,21 |
| verde-azulado | Verde azulado | #0F5C63 | 7,69 | #E7EFEF | 6,59 | #80A9AC | 5,76 | #2D3538 | 4,88 | 7,69 / 7,31 |
| tinta | Tinta | #2C4A8A | 8,56 | #EAEDF3 | 7,30 | #91A1C2 | 5,68 | #30343B | 4,81 | 8,56 / 7,21 |
| arena | Arena | #7A5A14 | 6,36 | #F2EEE8 | 5,51 | #B19E74 | 5,63 | #343330 | 4,82 | 6,36 / 7,15 |
| esmeralda | Esmeralda | #0B6B3A | 6,61 | #E7F0EB | 5,68 | #76AC91 | 5,68 | #2C3534 | 4,85 | 6,61 / 7,21 |
| indigo | Índigo | #4338CA | 7,90 | #ECEBFA | 6,71 | #9F9AE4 | 5,78 | #323340 | 4,88 | 7,90 / 7,33 |
| terracota | Terracota | #A8441F | 5,98 | #F6ECE9 | 5,15 | #CD937D | 5,67 | #383231 | 4,83 | 5,98 / 7,20 |
| violeta | Violeta | #7E22A3 | 7,94 | #F2E9F6 | 6,72 | #BE90D1 | 5,69 | #36313D | 4,87 | 7,94 / 7,23 |
| lima | Lima | #4D6B0A | 6,13 | #EDF0E6 | 5,32 | #96A86E | 5,71 | #31352F | 4,83 | 6,13 / 7,25 |

Todos cumplen ≥ 4,5:1 como texto sobre superficie, sobre `--sunken` y sobre su propia tinta. Decisión: el acento por defecto es un cobalto propio (no el cian del MVP) para que «Clásico» se distinga a primera vista y porque se aleja del matiz de los estados (verde, ámbar, rojo). Los nueve acentos del MVP conservan su matiz observado, ajustado en luminosidad para pasar el contraste en ambos modos. El acento no se usa como único indicio: la entrada activa lleva también peso de fuente y marca lateral.

#### 2.5.3 Estados (semánticos, invariantes)

Cada estado lleva siempre icono y texto además del color.

| Estado | Claro: sólido / texto / tinta | Oscuro: sólido / texto / tinta | Contrastes |
|---|---|---|---|
| `--ok` correcto | #1E7A3C / #16662F / #E9F6EE | #4CC17A / #6FD99A / #183425 | sólido sobre blanco 5,38; texto 7,06 sobre blanco y 6,35 sobre tinta; oscuro: sólido 7,00 y texto 9,16 sobre superficie, 7,75 sobre tinta |
| `--warn` aviso | #B26B00 / #7A4A00 / #FFF3DB | #E0A030 / #F2BE5C / #3A2D12 | sólido sobre blanco 4,20 (≥ 3, solo iconos y barras); texto 7,48 y 6,80 sobre tinta; oscuro: 7,02 / 9,34 / 7,86 |
| `--critical` crítico | #D0312D / #AF1F1B / #FDECEB | #F0605C / #FF8C88 / #3F1D1D | sólido 5,05; texto 6,92 y 6,05 sobre tinta; oscuro: 4,96 / 7,11 / 6,66 |
| `--nodata` sin dato | #7B828D / #555C66 / #F1F2F4 | #8E949E / #A9AEB7 / #2B2D31 | sólido 3,87; texto 6,75 y 6,03 sobre tinta; oscuro: 5,22 / 7,16 / 6,19. Borde discontinuo y fondo neutro (INV-03) |

Sólido sobre su tinta: claro 4,84 / 3,82 / 4,42 / 3,46 (≥ 3, solo iconos); oscuro 5,92 / 5,91 / 4,65 / 4,52. El sólido nunca lleva texto; el texto usa el token «texto».

#### 2.5.4 Categorías oficiales (fijas, no cambian con ninguna preferencia)

Relleno fijo y texto elegido para pasar 4,5:1 sobre el relleno; el relleno se acompaña siempre de la etiqueta y de un contorno de 1 px `--cat-edge` (el relleno solo no alcanza 3:1 contra la superficie en todos los casos, por eso no es el único indicio).

| Escala | Categoría (rótulo) | Relleno | Texto sobre relleno | Contraste del texto |
|---|---|---|---|---|
| IUV (OMS) | Bajo | #299501 | #000000 | 5,39 |
| IUV (OMS) | Moderado | #F7E400 | #000000 | 16,05 |
| IUV (OMS) | Alto | #F85900 | #000000 | 6,42 |
| IUV (OMS) | Muy alto | #D8001D | #FFFFFF | 5,33 |
| IUV (OMS) | Extremo | #6B49C8 | #FFFFFF | 6,15 |
| Calor (NWS) | Precaución | #FFE100 | #000000 | 16,02 |
| Calor (NWS) | Precaución extrema | #FFA500 | #000000 | 10,63 |
| Calor (NWS) | Peligro | #FF5A00 | #000000 | 6,71 |
| Calor (NWS) | Peligro extremo | #C00000 | #FFFFFF | 6,48 |

Los rangos son los de los maestros (IND-01 a IND-03). Los rellenos de calor son una aproximación del cuadro del NWS [SUPUESTO: contrastar con la fuente oficial en F2 antes de la compuerta]. Rótulos: «orientativa» junto a cada categoría una vez por vista; la predicción, «referencial».

#### 2.5.5 Series de datos y rampa secuencial

Seis series; cada una se distingue también por marcador y trazo (círculo, cuadrado, rombo, triángulo, cruz, guion), no solo por color. Contraste de la línea contra la superficie (≥ 3:1).

| Serie | Claro | Sobre blanco | Oscuro | Sobre superficie oscura |
|---|---|---|---|---|
| 1 | #1F5FBF | 6,09 | #6FA0F0 | 6,05 |
| 2 | #C2570C | 4,50 | #F08A47 | 6,40 |
| 3 | #0E7C5A | 5,19 | #3FC196 | 7,05 |
| 4 | #8A3FB5 | 6,07 | #C390E6 | 6,42 |
| 5 | #B3304F | 6,08 | #F27A96 | 6,07 |
| 6 | #5C636E | 6,06 | #B4BAC4 | 8,17 |

Rampa secuencial (mapa de calor día × hora, cinco pasos, valor mínimo a máximo). Claro: #EAF1FB, #BBD3F2, #7FA9E3, #3A6EC0, #1F4F9E; texto de celda #16181D en los tres primeros (15,62, 11,60, 7,35) y #FFFFFF en los dos últimos (5,03, 7,86). Oscuro (invertida, el máximo es el más claro): #25324A, #2F4D80, #4472BC, #7BA3E6, #BCD2F5; texto #FFFFFF en los tres primeros (12,85, 8,42, 4,80) y #111214 en los dos últimos (7,34, 12,21). Cada celda lleva su valor en texto o en el detalle; el color no es el único medio.

Rejilla de gráficos `--grid` #D5D9DE / #3A3D43 (decorativa); ejes y etiquetas en `--fg-3`. Toda gráfica trae su alternativa tabular (D-M65 del MVP).

#### 2.5.6 Tipografía

Familia por defecto: **Google Sans Flex** variable (DLT-051), autoalojada, subconjunto latino con tildes y `ñ`, `woff2` (una sola descarga, 50,87 kB en gzip, MEDIDO). Dígitos tabulares en toda cifra (`font-variant-numeric: tabular-nums`, clase `.num`). Ofrece `tnum` y una prueba de navegador compara el ancho de las cifras. Sustituto de métricas con `size-adjust` para mantener CLS ≤ 0,1.

Las medidas de texto salen de `rem` multiplicado por `--text-scale` (1, 1,143 o 1,286 según `textSize`); el espaciado es en `px` y no escala.

| Token | Valor con `normal` | Uso |
|---|---|---|
| `--fs-xs` | 12 px (0,75 rem) | rótulos de eje, notas; mínimo del texto principal |
| `--fs-sm` | 13 px (0,8125 rem) | secundaria, edades, tablas densas |
| `--fs-base` | 14 px (0,875 rem) | cuerpo y celdas |
| `--fs-view-title` | 20 px (1,25 rem) | título de la vista (único texto > 18 px además de la cifra) |
| `--fs-figure` | 22 px (1,375 rem) | cifra de condición |
| `--fs-figure-lg` | 24 px (1,5 rem) | tope de cualquier cifra por defecto |
| `--lh-body` / `--lh-row` | 1,4 / 1,25 | interlineado de lectura y de fila de una línea |
| `--fw-regular` / `--fw-medium` / `--fw-semibold` | 400 / 500 / 600 | solo tres pesos |

Con `large` (16 px) la cifra pasa a ≈ 25 px y con `xlarge` a ≈ 28 px; es elección de la persona y no cuenta para el criterio 5 de 06 §8, que se mide con el defecto. `--font-body` y `--font-display` apuntan a la familia elegida; las alternativas cargan al elegirse con `document.fonts.load` y se miden fuera de OC-03.

#### 2.5.7 Espaciado, densidad y dimensiones

Rejilla de 4 px: `--s-1`=4, `--s-2`=8, `--s-3`=12, `--s-4`=16, `--s-5`=20, `--s-6`=24, `--s-8`=32.

| Token | `compact` (defecto) | `comfortable` | `roomy` |
|---|---|---|---|
| `--gap` (entre módulos) | 8 px | 12 px | 16 px |
| `--pad-card` | 12 px | 16 px | 20 px |
| `--row-h` (fila de tabla o evento) | 28 px | 36 px | 44 px |
| `--control-h` (botón, campo) | 28 px | 32 px | 40 px |
| `--tile-h` (celda de condición) | 96 px | 112 px | 128 px |
| `--header-h` | 48 px | 56 px | 64 px |
| `--chip-h` | 24 px | 28 px | 32 px |

Todo objeto interactivo mide al menos 24 × 24 px (WCAG 2.5.8): en `compact` la fila y el control miden 28 px, los chips (también los de filtro) 24 px y los iconos solos tienen área de 28 × 28 px. `--sidebar-w`: 224 px abierta y 56 px plegada (en `floating`, con margen de 8 px y radio de tarjeta). `--content-max`: ninguno en `full`; 1440 px en `centered`. Panel lateral de detalle: 360 px (a 1366 px se superpone en vez de empujar).

#### 2.5.8 Radio y tipo de esquina

| Token | `sharp` | `soft` (defecto) | `round` |
|---|---|---|---|
| `--radius-card` | 2 px | 6 px | 20 px |
| `--radius-control` | 2 px | 6 px | 10 px |
| `--radius-inner` | 2 px | 4 px | 10 px |
| `--radius-overlay` | 4 px | 8 px | 20 px |
| `--radius-chip` | 2 px | 4 px | 999 px |

`--radius-inner` es el radio de lo que va dentro de una tarjeta (radio de la tarjeta menos su relleno, con mínimo de 4 px; fijo por nivel para que sea predecible). `corner="continuous"` agrega `corner-shape: squircle` bajo `@supports (corner-shape: squircle)`; sin soporte, queda el radio circular de arriba. [SUPUESTO: soporte de `corner-shape` en el navegador de la tesis; el respaldo lo cubre.]

#### 2.5.9 Profundidad

| Token | `flat` (defecto) | `soft` | `raised` |
|---|---|---|---|
| `--shadow-card` | ninguna (solo borde) | 0 1px 2px rgb(0 0 0 / 0,06) | 0 1px 2px rgb(0 0 0 / 0,08), 0 4px 12px rgb(0 0 0 / 0,08) |
| `--shadow-overlay` (menú, diálogo, panel lateral) | 0 4px 12px rgb(0 0 0 / 0,12) | 0 8px 24px rgb(0 0 0 / 0,14) | 0 12px 32px rgb(0 0 0 / 0,20) |
| Superficie en oscuro | `--surface` | `--surface` | tarjeta en `--raised` |

En modo oscuro la profundidad se expresa por nivel de superficie y borde, no por sombra (las sombras se reducen a la mitad). Prohibidas las sombras apiladas más allá de las dos capas de `raised`.

#### 2.5.10 Movimiento

| Token | `reduced` | `functional` (defecto) | `expressive` |
|---|---|---|---|
| `--dur-fast` | 0 ms | 80 ms | 120 ms |
| `--dur-base` | 0 ms | 120 ms | 240 ms |
| `--dur-slow` | 0 ms | 150 ms | 420 ms |
| `--ease` | linear | cubic-bezier(0,0,0.2,1) | cubic-bezier(0.2,0,0,1) |
| `--stagger` | 0 | 0 | 45 ms |
| `--flash` (dato nuevo) | 0 | 0 | 1 s |
| `--lift` (hover) | 0 | 0 | 2 px |

Solo se animan `opacity` y `transform` (nunca el diseño, para no mover el CLS). Con `prefers-reduced-motion: reduce` rige `reduced` en todo caso. Prohibidos en cualquier valor: retícula, contadores animados y degradados decorativos. Los fondos animados son una preferencia aparte y optativa (§2.4.1).

#### 2.5.11 Fondo sutil (solo `backdrop="subtle"`)

Una tinta estática del acento al 5 % (claro) u 8 % (oscuro) sobre `--bg`, sin degradado animado. Contraste de `--fg-3` sobre ella: 5,64 con Spazia y 5,67 con Lima en claro; 6,28 y 6,31 en oscuro (todos ≥ 4,5).

### 2.6 Contraste por token: método y control

- Texto ≥ 4,5:1 sobre cada superficie donde se use; componentes y gráficos ≥ 3:1; exentos: divisores decorativos, estados desactivados y logotipos.
- Cada tabla de §2.5 trae el contraste de su par principal. Los pares no listados se derivan de ellos: texto sobre `--hover`/`--sunken` no baja de 5,31 con `--fg-3` ni de 4,63 con `--placeholder` (calculado). Acento sobre `--hover`: mínimo de los 10 acentos 4,61 en claro y 5,18 en oscuro; `--accent-hover` sobre blanco 6,74 y sobre `--hover` 5,90 (claro), sobre `--raised` 6,42 y `--hover` 5,91 (oscuro) (mínimos CALCULADOS).
- El esqueleto incluye un control que recalcula esta matriz desde la hoja de tokens y falla si algún par baja del umbral (tarea T6). El cálculo de este documento se hizo con la misma fórmula.
- Invariantes que ninguna preferencia toca: colores de §2.5.3 y §2.5.4, contraste AA, objetivos de 24 × 24 px, `prefers-reduced-motion`.

### 2.7 Contenido

Español claro y breve; sin identificadores, siglas internas, trazas ni rótulos «simulado», «prueba» o «sintético» (salvo «Nodo emulado» en la consola del administrador); cada valor con edad y «sin dato» cuando toque; textos en el catálogo único (FE-96, lote F0-06); errores que dicen cómo resolver. Nombres de acentos y preajustes visibles: «Spazia», «Clásico», «Océano», etc.

### 2.8 Estados de interfaz

| Estado | Diseño |
|---|---|
| Vacío | Icono lineal de 16 px, una frase y la acción que lo resuelve; dentro del módulo, sin ocupar la pantalla |
| Carga | Bloques del tamaño final (sin salto); sin destello; pulso solo en `expressive` |
| Error | Frase con la causa en lenguaje llano y «Reintentar»; el resto de la vista sigue usable |
| Sin dato | Valor «sin dato», borde discontinuo y la edad del último dato (INV-03: nunca 0) |
| Dato vencido | Igual que sin dato, con el aviso de la edad |
| No autorizado | La ruta no existe en el menú; por URL, estado vacío «Esta sección no está disponible para tu rol» |
| Sin conexión | Aviso superior de una línea; los datos conservan su edad |

### 2.9 Mapa de navegación (SD-01) y vistas por rol

Las rutas están en inglés (D-25); los rótulos, en español. ✔ visible · ◐ visible con alcance reducido · — oculto. El selector de espacio de la cabecera fija el contexto («Todos» activa la vista multi-espacio, con color y nombre corto por espacio). `user` ve todos los espacios activos; `operator`, solo los asignados; `admin`, todos. Columna «Fase»: primera fase que la construye (`destinos.csv`); hasta entonces la entrada se oculta (R8).

| Grupo | Ruta | Rótulo | `user` | `operator` | `admin` | FE principales | Fase |
|---|---|---|---|---|---|---|---|
| — | `/login` | Ingreso | pública | pública | pública | FE-107 | F2 |
| Principal | `/` | Inicio | ✔ | ✔ | ✔ | FE-99, FE-36 | F4 |
| Principal | `/panel` | Panel | ✔ | ✔ | ✔ | FE-39, FE-45, FE-40, FE-72, FE-42, FE-98 | F1 |
| Principal | `/map` | Mapa | ✔ | ✔ (edita) | ✔ (edita) | FE-50, FE-104, FE-105, FE-106, FE-41 (QR: genera `operator` y `admin`; abrirlo exige ingreso) | F2 |
| Principal | `/bookings` | Reservas | ✔ | ✔ (gestiona) | ✔ | FE-01 a FE-03, FE-08, FE-09, FE-22, FE-10 | F2 |
| Principal | `/assistant` | Asistente | ◐ cuota mínima | ✔ | ✔ | FE-74, FE-110 | F4 |
| Principal | `/notices` | Avisos | ◐ leer, responder encuestas, reportar incidencia | ✔ | ✔ | FE-36, FE-28, FE-38, FE-20 | F3 |
| Operación | `/ops/alerts` | Alertas y reglas | — | ✔ sus espacios | ✔ | FE-43, FE-44, FE-108, FE-109 | F2 |
| Operación | `/ops/stats` | Estadísticas y reportes | ◐ solo perfil horario (FE-76) y sus propias reservas (FE-111), sin reportes ni cifras de otras personas | ✔ | ✔ | FE-46, FE-76, FE-111, FE-47, FE-73, FE-48, FE-86 | F3 |
| Operación | `/ops/comms` | Comunicaciones | — | ✔ | ✔ | FE-28, FE-29, FE-33, FE-35, FE-31 | F4 |
| Operación | `/ops/tasks` | Tareas | — | ◐ sus espacios; programadas solo de informe, boletín, aviso y orden a nodos | ✔ | FE-118, FE-15, FE-21, FE-26 (enlace de activos) | F3 |
| Operación | `/ops/devices` | Dispositivos | — | ✔ sus nodos | ✔ | FE-51, FE-55, FE-56, FE-59, FE-101, FE-63 | F1 |
| Operación | `/ops/detection` | Detección | — | ✔ sus nodos (sin la imagen de configuración y zonas, FE-66, solo `admin`) | ✔ | FE-65, FE-66, FE-67, FE-69, FE-70, FE-103 | F4 |
| Operación | `/ops/logs` | Registros | — | ◐ sus espacios | ✔ | FE-112 | F3 |
| Administración | `/admin/users` | Usuarios y roles | — | — | ✔ | FE-83 | F2 |
| Administración | `/admin/spaces` | Espacios | — | — | ✔ | FE-80, FE-81, FE-82, FE-26 | F1 |
| Administración | `/admin/nodes` | Nodos y flota | — | — | ✔ | FE-52 a FE-54, FE-57, FE-60, FE-62 | F3 |
| Administración | `/admin/models` | Modelos | — | — | ✔ | FE-64, FE-71 | F4 |
| Administración | `/admin/ai` | IA | — | — | ✔ | FE-116, FE-85, FE-84 | F4 |
| Administración | `/admin/api` | API y *webhooks* | — | — | ✔ | FE-87, FE-88, FE-89, FE-90 | F4 |
| Administración | `/admin/audit` | Auditoría | — | — | ✔ | FE-91, FE-61 | F3 |
| Administración | `/admin/costs` | Costos y observabilidad | — | — | ✔ | FE-93, FE-92 | F3 |
| Administración | `/admin/backup` | Respaldo | — | — | ✔ | FE-97 | F3 |
| Cuenta | `/profile` | Perfil y preferencias | ✔ | ✔ | ✔ | FE-95, FE-107, FE-30, FE-94 | F2 |
| Transversal | todas | Catálogo único de textos | ✔ | ✔ | ✔ | FE-96 (sin vista propia; 0 literales de interfaz fuera del catálogo, DLT-019) | F0 |

Reglas de navegación:
- Una sola lista de rutas alimenta la barra lateral, el enrutador y la guarda por rol; el rol sale de la sesión y el servidor decide siempre (PV-07).
- El estado de la vista (rango, variable, filtros, pestaña) vive en la URL, para compartir y volver atrás (idea de D-M56).
- Barra lateral: 224 px abierta y 56 px plegada; a menos de 768 px es un panel superpuesto abierto desde la cabecera; entrada activa con `--accent-soft`, peso medio y marca lateral de 2 px.
- Cabecera de 48 px: botón de barra, selector de espacio, búsqueda de comandos solo si se acepta PFE-02, centro de avisos con contador, estado de conexión y menú de la persona (Perfil, Salir).
- El grupo «Operación» aparece para `user` solo con «Estadísticas y reportes» reducido [SUPUESTO: FE-46, FE-76 y FE-111 lo asignan al usuario en alcance parcial]. Alcances ◐ (DLT-017): `user` en `/ops/stats` ve su perfil horario y sus propias reservas, nunca FE-73 (reportes); `operator` en `/ops/tasks` y `/ops/logs`, solo sus espacios asignados; todo fuera del alcance responde 403 en el servidor y se oculta en la interfaz. FE-66 es solo `admin`; FE-59 (modos del nodo) es de `operator` y `admin`. Las fases de las filas de FE-26, FE-62 y FE-89 son F5 (`destinos.csv`): hasta entonces su pestaña se oculta (R8).
- Alerta abierta más grave: aviso superior único (32 px) en la cabecera de contenido, con espacio, hora y «Ver detalle».

### 2.10 Esquemas de las vistas clave

**Panel de un espacio a 1366 × 768** (barra abierta de 224 px; contenido de 1118 px; `compact`). Alturas ESTIMADAS:

```
cabecera 48 | relleno 12
[aviso de alerta abierta, 32, solo si existe] + 8
título 20 px + chips (espacio, edad del dato, estado del nodo)        36 + 8
FILA 1 · condiciones, 5 celdas de 96: IUV (valor, categoría orientativa, mini gráfico) ·
         temperatura · humedad · ocupación sobre aforo · índice de condición (por qué)   96 + 8
FILA 2 · mapa (5/12) | gráfico del día con franja del día (7/12)                          272 + 8
FILA 3 · alertas abiertas, filas de 28 (5/12) | recomendaciones y mejor franja (4/12) |
         perfil de ocupación por hora (3/12)                                              ~212 + 12
```
Total ≈ 48 + 12 + 36 + 8 + 96 + 8 + 272 + 8 + 212 + 12 = 712 px sin aviso y 752 con aviso (CALCULADO sobre estimaciones; ≤ 768; el criterio medible es R11). La fila 2 y la 3 usan `fr` para absorber la diferencia.

**1920 × 1080** (contenido de 1696 px): la fila 1 pasa a 7 celdas del mismo alto (el catálogo de variables es enchufable); la fila 3 suma una cuarta columna (próximas reservas); las filas 2 y 3 crecen en alto con `fr` hasta repartir los 312 px extra (mapa y gráfico de 360 px, alertas con 8 filas), sin agrandar tipografía ni celdas.

**390 px**: una columna con el mismo orden de prioridad: aviso, condiciones (2 por fila), ocupación, alertas (3 filas y «Ver todas»), gráfico del día, mapa, recomendaciones, perfil de ocupación. Tablas con columnas prioritarias y el resto en el detalle; 0 px de desplazamiento horizontal; barra lateral superpuesta.

**Alertas y reglas**: tabla de filas de 28 px (hora, severidad con icono y texto, texto, espacio, duración como barra mínima, estado), filtros en una línea, selección por lote para reconocer, detalle en panel lateral de 360 px; sin contadores grandes en 0; reglas en pestaña propia.

**Reservas**: calendario semanal con cada franja sombreada por la condición esperada (categoría oficial a baja intensidad), lista a la derecha y detalle lateral.

### 2.11 Presupuesto de paquete inicial (RNF-17, OC-03)

Ruta de ingreso (`/panel`), con la preferencia por defecto, medido sobre el *build* de producción:

| Recurso | Presupuesto (gzip) | Referencia |
|---|---|---|
| JavaScript inicial (todos los fragmentos de la ruta) | ≤ 120 kB | MVP 115,24 kB; un valor de 142,66 kB superó el techo de 140 kB |
| CSS inicial | ≤ 20 kB | — |
| Fuente predeterminada | ≤ 51 kB (DLT-051), `woff2`, una sola | las alternativas (≤ 60 kB c/u) cargan al elegirse |
| Diferidos, sin contar | mapa, gráficos, editor, asistente, cada vista no inicial | fragmento del mapa del MVP 294,56 kB |

Total JS + CSS ≤ 140 kB. ESTIMADO: el valor se confirma al medir el esqueleto (lote F0-06); si ese valor lo exige, se ajusta con decisión registrada, nunca para que pase. Complemento de laboratorio en móvil: LCP ≤ 2,5 s, INP ≤ 200 ms, CLS ≤ 0,1.

### 2.12 Seguridad, módulos y datos

Sin contratos, tablas ni eventos nuevos. El *script* previo al pintado es en línea: la CSP debe admitirlo con *hash* (lo fija `dev-infra`). Las preferencias son datos del perfil sin información personal sensible.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Hoja de tokens (`tokens.css`): primitivos, semánticos, atributos, `@theme` de Tailwind 4 y mapeo de shadcn/ui | R1, R3, R10 | Control de tokens sin literales fuera de la hoja |
| T2 | Fuente predeterminada autoalojada, sustituto de métricas y cargador de alternativas | R6 | Red: solo una fuente en la carga inicial |
| T3 | *Script* previo al pintado y tienda de preferencias (`spazia.prefs.v1`) con validación | R2, R3 | CLS de carga ≤ 0,1; clave inválida vuelve al defecto |
| T4 | Preajustes «Spazia» y «Clásico» y evento `spazia:prefs` para gráficos y mapa | R1, R3 | `T-PREF` con cambio de acento, radio y densidad sin recarga |
| T5 | Marco de aplicación: cabecera, barra lateral, selector de espacio, aviso superior, guarda por rol y estado vacío de ruta no construida | R7, R8 | Menú por rol igual a §2.9 |
| T6 | Control de contraste recalculado desde `tokens.css` y barrido axe por combinación reducida | R4 | 0 fallas de contraste, 0 violaciones graves |
| T7 | Paso de presupuesto de paquete en la CI (X-24, X-26) | R9 | 141 kB falla; 139 kB pasa |
| T8 | Capturas FIG del esqueleto: dos preajustes, 1366 × 768, 1920 × 1080 y 390 px, claro y oscuro | R3, R4 | FIG con 0 px de desborde |

## 4. Verificación

- **Comandos.** Los fija F0-06: construcción del frontend, pruebas de componente, `@playwright/test` con `@axe-core/playwright`, control de tokens y de presupuesto. [NO VERIFICADO: aún no existe `frontend/`].
- **Resultado esperado.** 0 violaciones graves o críticas de axe; 0 errores de consola; 0 literales de estilo fuera de la hoja de tokens; presupuesto de §2.11 cumplido.
- **Pruebas con datos sintéticos (DLT-022).** Las medidas de R11 y las capturas FIG usan el emulador con reloj acelerado e historia sintética de semilla fija; toda cifra se rotula MEDIDO (reloj acelerado, datos sintéticos) y ninguna corrida supera unos 30 min.
- **Filas de evidencia previstas.** EV (MEDIDO) del tamaño del paquete inicial y de CLS de carga con ambos preajustes; EV de contraste (recálculo de la matriz).
- **Capturas previstas.** FIG-### del esqueleto por preajuste («Spazia» y «Clásico»), más una con acento y densidad no predeterminados, a 1366 × 768, 1920 × 1080 y 390 px, claro y oscuro.

## 5. Antecedente en el prototipo

Se consultó `feat/panel-moderno` (`9c42b17`): `prefs.ts` (15 preferencias, 9 acentos, 12 fuentes, claves versionadas, validación por campo), `nav.ts` (una lista alimenta barra, paleta y enrutador), la vista Panel, la referencia visual y las seis capturas. Se toman: los niveles de superficie en oscuro, la escala por variables de diseño (sin `zoom`), la validación por campo y la sincronización entre pestañas, la lista única de navegación y el estado en la URL, el dato vencido con borde discontinuo. Se mejora: densidad compacta por defecto, cabecera y barra más bajas, un acento sobrio, más tipos de radio y esquina, tamaño de texto, movimiento en tres niveles, contraste calculado por token. Se descarta: fondo animado por defecto y retícula, sombras por capas, tintes por tarjeta, tope de 1500 px (FE-206 retoma los fondos como opción, §2.4.1). Detalle por área en `INVENTARIO_MVP_FRONTEND.md`.

## 6. Riesgos

| Riesgo | Prob. | Impacto | Mitigación |
|---|---|---|---|
| El Panel no entra en 768 px con datos reales y alerta abierta (el MVP ya excedía 144 px) | media | alto | Alturas de §2.10 con `fr` y control en F2; la celda de condición y el aviso son de alto fijo; se mide en FIG |
| Fuente predeterminada sin `tnum` fiable | baja | medio | Prueba de navegador de cifras tabulares; respaldo IBM Plex Sans |
| `corner-shape` sin soporte | media | bajo | Respaldo circular obligatorio |
| Rellenos NWS aproximados | media | bajo | [SUPUESTO] contrastar con la fuente oficial en F2 |
| El presupuesto de 120 kB no alcanza con shadcn y el enrutador | media | medio | Fragmentos por ruta; se mide en F0-06 y se registra la decisión |
| *Script* previo al pintado frente a la CSP | baja | medio | *Hash* en la CSP; la coordina `dev-infra` en F0-06 |

Preguntas abiertas:
- Pregunta abierta: PFE-01, series combinadas de hasta cuatro variables con bloques guardados para reportes (el «Constructor de gráficos» del MVP). Recomendación: aceptar, como extensión de FE-42 en F3.
- Pregunta abierta: PFE-02, paleta de comandos con Ctrl K para ir a una vista o espacio (la tenía el MVP). Recomendación: aceptar, es solo navegación y sin costo de nube.
- Pregunta abierta: `anexos/catalogo.csv` aún muestra FE-41 y FE-96 como «Retiradas», contra DLT-004, DLT-019 y CFL-019 (residuo). Recomendación: corregir `catalogo.csv` por el cauce de deltas; `destinos.csv` es correcto y no se toca.
