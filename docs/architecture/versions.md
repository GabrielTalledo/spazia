# Versiones de los componentes

Registro de la versión fijada de cada componente, con su fuente oficial y la fecha en que se verificó (03 §13.1, 06 §7). Una versión solo cambia mediante una ADR (`docs/adr/`). Nunca `@latest`.

**Verificación.** 2026-11-25, consulta directa a las fuentes indicadas (API de publicaciones de GitHub, registro de npm, PyPI, Maven Central, Adoptium, go.dev y endoflife.date). «Local» es lo medido en el equipo de desarrollo. Lo que no se pudo comprobar se marca [NO VERIFICADO] y no debe fijarse sin verificarlo.

## Plataforma y lenguajes
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| Java (Temurin, LTS) | 21.0.13+2 | [api.adoptium.net](https://api.adoptium.net/v3/assets/latest/21/hotspot) | 2026-11-25 |
| Maven | 3.9.16 | [repo.maven.apache.org](https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/maven-metadata.xml) | 2026-11-25 |
| Spring Boot | 4.1.2 | [GitHub: spring-projects/spring-boot](https://github.com/spring-projects/spring-boot/releases) | 2026-11-25 |
| Spring Modulith | 2.1.1 (fijada por el diseño, R-920); la última publicada es 2.2.0 | [GitHub: spring-projects/spring-modulith](https://github.com/spring-projects/spring-modulith/releases) | 2026-11-25 |
| PostgreSQL | 18.7 (soporte hasta 2030-11-14) | [endoflife.date](https://endoflife.date/postgresql); imagen oficial `postgres:18-trixie` | 2026-11-25; 18.7 MEDIDO en la Compose local |
| `pg_partman` | 5.5.1 | [GitHub: pgpartman/pg_partman](https://github.com/pgpartman/pg_partman/releases) | 2026-11-25; 5.5.1 MEDIDO en la Compose local |
| `pg_cron` | 1.6.8 publicada; extensión 1.6 | [GitHub: citusdata/pg_cron](https://github.com/citusdata/pg_cron/releases) | 2026-11-25; 1.6 MEDIDO en la Compose local; versión del paquete Debian [NO VERIFICADO] |
| `btree_gist` | 1.8 (módulo `contrib` de PostgreSQL 18) | Incluida con PostgreSQL | 2026-11-25; MEDIDO |
| Node.js | 24.22.3 (LTS hasta 2028-04-30); 22.23.5 termina el 2027-04-30 | [endoflife.date](https://endoflife.date/nodejs) | 2026-11-25; local 22.14.0 |
| Python (herramientas y CI) | 3.12 en la CI; 3.13.18 última de su serie | [endoflife.date](https://endoflife.date/python) | 2026-11-25 |
| Python en el nodo | 3.13 (Debian 13 «Trixie» trae `python3` 3.13.5-1; la CI prueba 3.12 y 3.13) | [Raspberry Pi OS, notas de versión](https://downloads.raspberrypi.com/raspios_arm64/release_notes.txt) y [packages.debian.org/trixie/python3](https://packages.debian.org/trixie/python3) | 2026-11-25; imagen vigente `raspios_arm64-2026-10-06`; ejecución en el equipo físico [NO VERIFICADO] hasta aprovisionar el nodo |
| Go | 1.27.4 | [go.dev/dl](https://go.dev/dl/?mode=json) | 2026-11-25 |
| k6 | 2.4.0 | [GitHub: grafana/k6](https://github.com/grafana/k6/releases) | 2026-11-25 |
| OpenTofu | 1.13.10 (local 1.13.9) | [GitHub: opentofu/opentofu](https://github.com/opentofu/opentofu/releases) | 2026-11-25 |

## Interfaz
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| React | 19.3.1 | [npm: react](https://www.npmjs.com/package/react) | 2026-11-25 |
| Vite | 8.3.8 | [npm: vite](https://www.npmjs.com/package/vite) | 2026-11-25 |
| Tailwind CSS | 4.3.5 | [npm: tailwindcss](https://www.npmjs.com/package/tailwindcss) | 2026-11-25 |
| shadcn (CLI) | 4.23.0 | [npm: shadcn](https://www.npmjs.com/package/shadcn) | 2026-11-25 |
| TypeScript | 7.0.2 | [npm: typescript](https://www.npmjs.com/package/typescript) | 2026-11-25; compatibilidad con ESLint y Vite [NO VERIFICADO] |
| TanStack Query | 5.108.4 | [npm: @tanstack/react-query](https://www.npmjs.com/package/@tanstack/react-query) | 2026-11-25 |
| Recharts | 3.11.1 | [npm: recharts](https://www.npmjs.com/package/recharts) | 2026-11-25 |
| Leaflet | 1.9.4 | [npm: leaflet](https://www.npmjs.com/package/leaflet) | 2026-11-25 |
| Prettier | 3.10.1 | [npm: prettier](https://www.npmjs.com/package/prettier) | 2026-11-25 |
| ESLint | 10.15.0 | [npm: eslint](https://www.npmjs.com/package/eslint) | 2026-11-25 |
| Vitest | 5.1.1 | [npm: vitest](https://www.npmjs.com/package/vitest) | 2026-11-25 |
| Playwright (`@playwright/test`) | 1.65.1 | [npm: @playwright/test](https://www.npmjs.com/package/@playwright/test) | 2026-11-25 |
| `@axe-core/playwright` | 4.14.1 | [npm](https://www.npmjs.com/package/@axe-core/playwright) | 2026-11-25 |
| Playwright CLI (`@playwright/cli`) | 0.1.25 | [npm](https://www.npmjs.com/package/@playwright/cli) | 2026-11-25 |

## Herramientas de calidad, nodo y CI
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| Ruff | 0.17.6 | [PyPI](https://pypi.org/project/ruff/) | 2026-11-25 |
| pytest | 9.2.0 | [PyPI](https://pypi.org/project/pytest/) | 2026-11-25 |
| sqlfluff | 4.5.0 | [PyPI](https://pypi.org/project/sqlfluff/) | 2026-11-25 |
| AWS IoT Device SDK for Python v2 (`awsiotsdk`) | 1.31.0 (publicada 2026-07-24; exige `awscrt==0.36.1`, `>=3.8`) | [PyPI](https://pypi.org/project/awsiotsdk/) | 2026-11-25 |
| `aiohttp` (servidor y cliente de pruebas del agente) | 3.14.5 (publicada 2026-10-11) | [PyPI](https://pypi.org/project/aiohttp/) | 2026-11-25 |
| `boto3` (solo el alta del nodo; `edge/requirements-enroll.txt`, fuera del agente real) | 1.44.12 (publicada 2026-11-25) | [PyPI](https://pypi.org/project/boto3/) | 2026-11-25 |
| `awscrt` (extensión nativa del SDK, ARM64) | 0.36.1 (la última publicada es 0.38.2; la fija el SDK); ruedas `cp311-abi3` y `cp313-abi3` `manylinux2014_aarch64` publicadas 2026-07-22, sin compilar en el nodo | [PyPI](https://pypi.org/project/awscrt/0.36.1/) | 2026-11-25; carga en 3.13 x86-64 MEDIDO; en ARM64 real [NO VERIFICADO] |
| ALPN de IoT Core para MQTT por 443 | `x-amzn-mqtt-ca` (puerto 443, autenticación con certificado X.509) | [AWS IoT Core: protocolos, puertos y ALPN](https://docs.aws.amazon.com/iot/latest/developerguide/protocols.html) | 2026-11-25 |
| `jsonschema` (CI de contratos) | 4.26.0 | [PyPI](https://pypi.org/project/jsonschema/) | 2026-11-25 |
| `pyyaml` (CI de contratos) | 6.0.4 | [PyPI](https://pypi.org/project/pyyaml/) | 2026-11-25 |
| gitleaks | 8.30.1 (SHA-256 del binario de Linux en `secrets.yml`) | [GitHub: gitleaks/gitleaks](https://github.com/gitleaks/gitleaks/releases) | 2026-11-25 |
| Imagen base de la base local | `postgres:18-trixie`, digest `sha256:c699303802…1f0b6b` | [Docker Hub](https://hub.docker.com/_/postgres) | 2026-11-25 |
| Imagen de compilación del núcleo | `eclipse-temurin:21-jdk-noble`, digest `sha256:dc333cda…6708de` | [Docker Hub](https://hub.docker.com/_/eclipse-temurin) | 2026-11-25 |
| Imagen para jlink del núcleo (ARM64) | `eclipse-temurin:21-jdk-alpine`, digest `sha256:c07bb82e…d22f13` | [Docker Hub](https://hub.docker.com/_/eclipse-temurin) | 2026-11-25 |
| Imagen de ejecución del núcleo | `alpine:3.22` + JRE 21 recortado con jlink, digest `sha256:49340b34…e898f`; imagen arm64 98,7 MB MEDIDO | [Docker Hub](https://hub.docker.com/_/alpine) | 2026-11-25 |
| Cliente `pg_dump` de la imagen del núcleo | `postgres:18-alpine3.23`, digest `sha256:339a86bf…3059d5` (18.7); imagen amd64 de 158 MB MEDIDO, arm64 [NO VERIFICADO] | [Docker Hub](https://hub.docker.com/_/postgres) | 2026-11-28 |
| `actions/checkout` | v7.0.1 (`3d3c42e5…`) | [GitHub](https://github.com/actions/checkout) | 2026-11-25 |
| `actions/setup-python` | v7.1.0 (`6d4fd22b…`) | [GitHub](https://github.com/actions/setup-python) | 2026-11-25 |
| `actions/setup-go` | v7.1.0 (`d8cbb804…`) | [GitHub](https://github.com/actions/setup-go) | 2026-11-25 |
| `actions/setup-java` | v6.3.0 (`d1374f8a…`) | [GitHub](https://github.com/actions/setup-java) | 2026-11-25 |
| `opentofu/setup-opentofu` | v2.0.2 (`a1320f89…`) | [GitHub](https://github.com/opentofu/setup-opentofu) | 2026-11-25 |

## Servidores MCP y herramientas del taller
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| `mcp-proxy-for-aws-cli` | 2.0.0 | [PyPI](https://pypi.org/project/mcp-proxy-for-aws-cli/) | 2026-11-25 |
| `chrome-devtools-mcp` | 1.14.0 | [npm](https://www.npmjs.com/package/chrome-devtools-mcp) | 2026-11-25 |
| `@playwright/mcp` | 0.0.86 | [npm](https://www.npmjs.com/package/@playwright/mcp) | 2026-11-25 |
| `postgres-mcp` (Postgres MCP Pro) | 0.3.0 | [PyPI](https://pypi.org/project/postgres-mcp/) | 2026-11-25 |
| `shadcn` MCP | el de la CLI 4.23.0 | ver «Interfaz» | 2026-11-25 |
| Git | local 2.39.1; la versión estable más reciente [NO VERIFICADO] | [git-scm.com](https://git-scm.com/downloads) | 2026-11-25; falta llegar a 2.45 (AA-13) |
| Docker (motor / Compose) | local 26.1.1 / 2.27.0; últimas [NO VERIFICADO] | [docs.docker.com](https://docs.docker.com/) | 2026-11-25 |
| GitHub CLI | local 2.105.0 | [GitHub: cli/cli](https://github.com/cli/cli/releases) | 2026-11-25 |
| `uv` | local 0.13.10 | [GitHub: astral-sh/uv](https://github.com/astral-sh/uv/releases) | 2026-11-25 |

## Esqueletos de F0-06 (núcleo, web y nodo)
Versiones fijadas en `backend/pom.xml` y `frontend/package-lock.json`; comprobadas con `./mvnw verify` y con `npm ci`, `lint`, `test`, `build` y `budget` (2026-11-25). Fuente: registro del paquete en npm o Maven Central.
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| Spring Boot / Spring Modulith | 4.1.2 / 2.1.1 (compatibles: `ApplicationModules.verify()` y 5 pruebas en verde) | [Maven Central](https://central.sonatype.com/) | 2026-11-25 |
| `react`, `react-dom` | 19.3.1 | [npm](https://www.npmjs.com/package/react) | 2026-11-25 |
| `react-router` | 8.5.3 | [npm](https://www.npmjs.com/package/react-router) | 2026-11-25 |
| `vite`, `@vitejs/plugin-react` | 8.3.8, 6.3.0 | [npm](https://www.npmjs.com/package/vite) | 2026-11-25 |
| `tailwindcss`, `@tailwindcss/vite` | 4.3.5 | [npm](https://www.npmjs.com/package/tailwindcss) | 2026-11-25 |
| `typescript` | 7.0.2 (sin API de JS; ver ADR de TS 7) | [npm](https://www.npmjs.com/package/typescript) | 2026-11-25 |
| `eslint`, `@eslint/js`, `eslint-plugin-react-hooks`, `globals`, `oxc-parser` | 10.15.0, 10.0.1, 7.1.1, 17.14.0, 0.160.0 | [npm](https://www.npmjs.com/package/eslint) | 2026-11-25 |
| `prettier` | 3.10.1 | [npm](https://www.npmjs.com/package/prettier) | 2026-11-25 |
| `vitest`, `jsdom` | 5.1.1, 29.1.1 | [npm](https://www.npmjs.com/package/vitest) | 2026-11-25 |
| `@playwright/test`, `@axe-core/playwright` | 1.65.1, 4.14.1 | [npm](https://www.npmjs.com/package/@playwright/test) | 2026-11-25 |
| `@radix-ui/react-slot`, `class-variance-authority`, `clsx`, `lucide-react` | 1.5.0, 0.7.1, 2.1.1, 1.80.0 | [npm](https://www.npmjs.com/package/lucide-react) | 2026-11-25 |
| `uplot` (ADR-0008; se agrega con la vista del panel) | 1.6.32 (MIT) (instalada en package.json; gzip diferido ≈22,24 kB MEDIDO en build) | [npm](https://www.npmjs.com/package/uplot) | 2026-11-25 |
| `@fontsource(-variable)/*` (inter, geist, manrope, plus-jakarta-sans, dm-sans, work-sans, lexend, source-sans-3, ibm-plex-sans, atkinson-hyperlegible) | 5.3.0 (source-sans-3: 5.3.1) | [npm](https://www.npmjs.com/package/@fontsource/inter) | 2026-11-25 |
| `typescript` 5.9.3 y `openapi-typescript` 7.13.0 (solo `npx` en `scripts/gen-api.mjs`) | 5.9.3, 7.13.0 | [npm](https://www.npmjs.com/package/openapi-typescript) | 2026-11-25 |
| `ruff`, `pytest`, `awsiotsdk` (nodo, con hashes en `edge/requirements*.txt`) | ver los archivos | [PyPI](https://pypi.org/project/ruff/) | 2026-11-25 |

## Base de datos del núcleo (LOTE-F1-02)
Versiones resueltas por Spring Boot 4.1.2 en `backend/pom.xml` (MEDIDO con `./mvnw dependency:tree`, 2026-11-25). Fuente de la API: documentación oficial consultada con context7 el 2026-11-25.
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| Flyway (`flyway-core`) y `flyway-database-postgresql` | 12.4.0 (gestionada por Boot; sin versión en el `pom.xml`). Desde Flyway 10 el soporte de PostgreSQL es un módulo aparte, por eso se declara `flyway-database-postgresql` | [Flyway: PostgreSQL Database](https://github.com/flyway/flyway/blob/main/documentation/Reference/Database%20Driver%20Reference/PostgreSQL%20Database.md) | 2026-11-25; dependencia y versión MEDIDAS; la última publicada [NO VERIFICADO] |
| `spring-boot-starter-flyway` | 4.1.2 (arrancador de Boot 4; la autoconfiguración de Flyway ya no viene en `spring-boot-starter-jdbc`) | [Maven Central](https://central.sonatype.com/) | 2026-11-25; MEDIDO por la resolución de Maven |
| Controlador JDBC `org.postgresql:postgresql` | 42.7.14 (gestionada por Boot) | [jdbc.postgresql.org](https://jdbc.postgresql.org/) | 2026-11-25; MEDIDO; la última publicada [NO VERIFICADO] |
| Testcontainers (`testcontainers-postgresql`) | 2.0.5 (gestionada por Boot). En la serie 2.x el artefacto sigue llamándose `testcontainers-postgresql` y la clase es `org.testcontainers.postgresql.PostgreSQLContainer` | [Testcontainers: módulo PostgreSQL](https://github.com/testcontainers/testcontainers-java/blob/main/docs/modules/databases/postgres.md) | 2026-11-25; MEDIDO |
| `pg_partman` en RDS PostgreSQL 18 | 5.4.3 según `data-model.md` §1; la disponibilidad en RDS y su versión exacta [NO VERIFICADO] hasta LOTE-F1-03 | [Documentación de RDS](https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/) | pendiente |
| Compatibilidad de `partman.create_parent` con 5.4.3 y 5.5.1 | Las migraciones usan `p_parent_table`, `p_control`, `p_interval`, `p_type`, `p_premake`, `p_start_partition` y `p_default_table`, parámetros presentes en la serie 5.x; con 5.5.1 MEDIDO (47 tablas, 326 particiones); con 5.4.3 [NO VERIFICADO] | [GitHub: pgpartman/pg_partman](https://github.com/pgpartman/pg_partman/blob/development/doc/pg_partman.md) | 2026-11-25 |

## Ingesta del nodo (LOTE-F1-04)
Versiones fijadas en `backend/pom.xml` y en la Compose local. Fuente: metadatos de Maven Central (`maven-metadata.xml`) y Docker Hub consultados el 2026-11-25; API consultada con context7 el mismo día.
| Componente | Versión | Fuente oficial | Verificación |
|---|---|---|---|
| SDK de AWS para Java 2.x (`software.amazon.awssdk:bom`, módulo `sqs`) | 2.59.9 (BOM; ADR-0004 opción A) | [Maven Central](https://repo.maven.apache.org/maven2/software/amazon/awssdk/bom/maven-metadata.xml) | 2026-11-25; MEDIDO en la resolución de Maven |
| Resilience4j (`resilience4j-circuitbreaker`, solo el núcleo, sin arrancador) | 2.4.0. El arrancador `resilience4j-spring-boot3` también está en 2.4.0, pero su compatibilidad con Spring Boot 4.1.2 es [NO VERIFICADO]; por eso se usa la biblioteca sin autoconfiguración | [Maven Central](https://repo.maven.apache.org/maven2/io/github/resilience4j/resilience4j-circuitbreaker/maven-metadata.xml); [documentación](https://resilience4j.readme.io/docs/circuitbreaker) | 2026-11-25; MEDIDO en la resolución de Maven |
| Validador JSON Schema 2020-12 (`com.networknt:json-schema-validator`) | 3.0.9 (usa Jackson 3, `tools.jackson`, igual que Spring Boot 4) | [GitHub: networknt/json-schema-validator](https://github.com/networknt/json-schema-validator) | 2026-11-25; API consultada con context7 |
| Micrometer (`micrometer-core`) | gestionada por Spring Boot 4.1.2 | [Maven Central](https://central.sonatype.com/) | 2026-11-25 |
| Awaitility (pruebas) | gestionada por Spring Boot 4.1.2 (última publicada 4.3.0) | [Maven Central](https://repo.maven.apache.org/maven2/org/awaitility/awaitility/maven-metadata.xml) | 2026-11-25 |
| Emulador de SQS ElasticMQ, imagen `softwaremill/elasticmq-native` | 1.7.1 (estable); 2.0.0-rc1 es candidata y no se fija | [Docker Hub](https://hub.docker.com/r/softwaremill/elasticmq-native); [GitHub](https://github.com/softwaremill/elasticmq) | 2026-11-25; digest [NO VERIFICADO] |
| Testcontainers para el emulador | `GenericContainer` del módulo `testcontainers` 2.0.5 (gestionada por Boot); no existe módulo específico de ElasticMQ | [Testcontainers](https://java.testcontainers.org/) | 2026-11-25 |

## Lectura en vivo: caché, LISTEN/NOTIFY y SSE (LOTE-F1-05)
API consultada con context7 el 2026-11-25 (documentación oficial); versión de Maven Central el mismo día.
| Componente | Versión y hecho verificado | Fuente oficial | Verificación |
|---|---|---|---|
| Caffeine (`com.github.ben-manes.caffeine:caffeine`) | Última publicada 3.3.1; la serie 3.x exige Java 11 o superior (Java 21 cumple). API: `Caffeine.newBuilder().expireAfterWrite(...).maximumSize(...)`, `Cache.get(clave, función)` atómico. Versión que gestiona Spring Boot 4.1.2 [NO VERIFICADO] (en `~/.m2` local hay 3.1.8 y 3.2.4, sin relación comprobada con este `pom.xml`); se añadió al `pom.xml` sin versión (la gestiona el *parent* de Spring Boot) para `shared.SeriesCache` (LOTE-F1-05); la versión efectiva se confirma con `dependency:tree` | [GitHub: ben-manes/caffeine](https://github.com/ben-manes/caffeine); [Maven Central](https://repo.maven.apache.org/maven2/com/github/ben-manes/caffeine/caffeine/maven-metadata.xml) | 2026-11-25; API y última versión verificadas |
| Caché de Spring Boot con Caffeine | Si Caffeine está en el classpath y se usa `spring-boot-starter-cache`, se autoconfigura `CaffeineCacheManager`; se ajusta con `spring.cache.caffeine.spec` (p. ej. `maximumSize=500,expireAfterAccess=600s`) o con un bean `Caffeine`/`CaffeineSpec` | [Spring Boot: Caching](https://docs.spring.io/spring-boot/reference/io/caching.html) | 2026-11-25; comportamiento en 4.1.2 [NO VERIFICADO] (documentación de la rama principal) |
| `PGConnection.getNotifications(int timeoutMillis)` (pgjdbc 42.7.14, gestionada por Boot) | Devuelve `PGNotification[]` o `null` si no hay; `0` bloquea indefinidamente, `> 0` espera hasta ese plazo o hasta recibir al menos una (varias llegan en un lote). Existe desde 7.3. Se obtiene con `conn.unwrap(PGConnection.class)` tras `LISTEN canal`. Con plazo, las demás hebras que usen la misma conexión se bloquean: la escucha debe tener conexión dedicada, fuera del pool de peticiones | [pgjdbc: PGConnection](https://jdbc.postgresql.org/documentation/publicapi/org/postgresql/PGConnection.html); [guía de pgjdbc](https://jdbc.postgresql.org/documentation/server-prepare/) | 2026-11-25; que 42.7.14 conserve esta firma [NO VERIFICADO] (la documentación no indica versión) |
| `SseEmitter` de Spring MVC (Spring Framework gestionado por Boot 4.1.2) | Hereda de `ResponseBodyEmitter`; el plazo del emisor se convierte en el plazo de la petición asíncrona (`DeferredResult`); `onTimeout`, `onCompletion` y `onError` se invocan desde hilo del contenedor y cubren cierre por plazo, error o red caída (hook definitivo para liberar recursos). Desde 6.2 se admiten varios callbacks `onTimeout` | [Spring Framework: peticiones asíncronas](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html); [javadoc de `ResponseBodyEmitter`](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/web/servlet/mvc/method/annotation/ResponseBodyEmitter.html) | 2026-11-25; versión exacta de Spring Framework en 4.1.2 [NO VERIFICADO] |
| Hilos virtuales con Spring Boot y Tomcat | Requieren Java 21 o superior (se recomienda 24+); se activan con `spring.threads.virtual.enabled=true`, que configura Tomcat y `applicationTaskExecutor` (`SimpleAsyncTaskExecutor`) con hilos virtuales. Los hilos virtuales son demonio (conviene `spring.main.keep-alive=true`) y pueden anclarse («pinned»); con ellos los parámetros de pools de hilos dejan de aplicar. Con Java 21.0.13 el anclaje por `synchronized` es posible [NO VERIFICADO en este núcleo] | [Spring Boot: SpringApplication, hilos virtuales](https://docs.spring.io/spring-boot/reference/features/spring-application.html#features.spring-application.virtual-threads) | 2026-11-25; comportamiento en este núcleo no medido |

## Dispositivos: clientes de IoT y registro de publicaciones (LOTE-F1-06)
API y esquema consultados con context7 el 2026-11-25; versiones de los metadatos de Maven Central el mismo día.
| Componente | Versión y hecho verificado | Fuente oficial | Verificación |
|---|---|---|---|
| Cliente IoT del SDK de Java 2.x (`software.amazon.awssdk:iot`, clase `IotClient`) | Última publicada 2.59.10; el proyecto fija el BOM en 2.59.9 (ADR-0004), que gestiona la versión del módulo, sin versión propia en el `pom.xml`. Se usa para `ListThingPrincipals`, `UpdateCertificate` y `DescribeEndpoint` | [Maven Central](https://repo.maven.apache.org/maven2/software/amazon/awssdk/iot/maven-metadata.xml); [GitHub: aws/aws-sdk-java-v2](https://github.com/aws/aws-sdk-java-v2) | 2026-11-25; versión MEDIDA en Maven Central; firmas de las operaciones [NO VERIFICADO] hasta compilar |
| Cliente IoT Data Plane (`software.amazon.awssdk:iotdataplane`, clase `IotDataPlaneClient`) | Última publicada 2.59.10; mismo BOM. Se usa para `UpdateThingShadow`, `GetThingShadow` (con `shadowName`) y `Publish` (QoS 1). Requiere `endpointOverride` con el endpoint de datos de la cuenta | [Maven Central](https://repo.maven.apache.org/maven2/software/amazon/awssdk/iotdataplane/maven-metadata.xml); [GitHub: aws/aws-sdk-java-v2](https://github.com/aws/aws-sdk-java-v2) | 2026-11-25; versión MEDIDA; operaciones [NO VERIFICADO] hasta compilar |
| Registro de publicaciones JDBC de Spring Modulith (`spring-modulith-events-jdbc`) | Última publicada 2.2.0; el proyecto usa 2.1.1 (R-920). Esquema v2 (`use-legacy-structure=false`, por defecto) con `status`, `completion_attempts` y `last_resubmission_date`. Si la tabla ya existe, la creación automática se omite; con Flyway se desactiva con `spring.modulith.events.jdbc.schema-initialization.enabled=false` | [schema-postgresql.sql v2](https://github.com/spring-projects/spring-modulith/blob/main/spring-modulith-events/spring-modulith-events-jdbc/src/main/resources/org/springframework/modulith/events/jdbc/schemas/v2/schema-postgresql.sql); [apéndice](https://github.com/spring-projects/spring-modulith/blob/main/src/docs/antora/modules/ROOT/pages/appendix.adoc) | 2026-11-25; DDL idéntico en la rama `2.1.x` MEDIDO |

DDL propuesto para `V<AAAAMMDDHHMM>__shared_event_publication.sql` (copia del esquema v2 oficial; sin `space_id` porque es infraestructura del marco, no tabla operativa):
```sql
CREATE TABLE IF NOT EXISTS event_publication
(
  id                     UUID NOT NULL,
  listener_id            TEXT NOT NULL,
  event_type             TEXT NOT NULL,
  serialized_event       TEXT NOT NULL,
  publication_date       TIMESTAMP WITH TIME ZONE NOT NULL,
  completion_date        TIMESTAMP WITH TIME ZONE,
  status                 TEXT,
  completion_attempts    INT,
  last_resubmission_date TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (id)
);
CREATE INDEX IF NOT EXISTS event_publication_serialized_event_hash_idx ON event_publication USING hash(serialized_event);
CREATE INDEX IF NOT EXISTS event_publication_by_completion_date_idx ON event_publication (completion_date);
```

## Reportes y correo (LOTE-F3-01)

| Componente | Versión y hecho verificado | Fuente oficial | Verificación |
|---|---|---|---|
| OpenPDF (`com.github.librepdf:openpdf`) | Última publicada 3.0.6; desde 3.x el paquete es `org.openpdf` (antes `com.lowagie`). Licencia LGPL 2.1 o MPL 2.0. Genera los reportes en PDF dentro del núcleo (ADR-0015) | [Maven Central](https://repo.maven.apache.org/maven2/com/github/librepdf/openpdf/maven-metadata.xml); [GitHub: LibrePDF/OpenPDF](https://github.com/LibrePDF/OpenPDF) | 2026-11-26; versión MEDIDA en Maven Central; API [NO VERIFICADO] hasta LOTE-F3-03 |
| fastexcel (`org.dhatim:fastexcel`) | Última publicada 0.20.3; escritura por flujo de `.xlsx` sin cargar el libro en memoria. Licencia Apache 2.0 (ADR-0015) | [Maven Central](https://repo.maven.apache.org/maven2/org/dhatim/fastexcel/maven-metadata.xml); [GitHub: dhatim/fastexcel](https://github.com/dhatim/fastexcel) | 2026-11-26; versión MEDIDA; API [NO VERIFICADO] hasta LOTE-F3-03 |
| Alternativas descartadas | Apache PDFBox 3.0.8 (bajo nivel, más código de maquetación) y Apache POI `poi-ooxml` 6.0.0 (modelo en memoria, paquete mayor) | [PDFBox](https://repo.maven.apache.org/maven2/org/apache/pdfbox/pdfbox/maven-metadata.xml); [POI](https://repo.maven.apache.org/maven2/org/apache/poi/poi-ooxml/maven-metadata.xml) | 2026-11-26; versiones MEDIDAS |
| Correo (ADR-0016) | Sin SDK nuevo en este lote: el adaptador del proveedor usa el cliente HTTP del JDK; el adaptador de SES usaría `sesv2` del BOM 2.59.9 cuando se habilite (AA-06) | [Maven Central: sesv2](https://repo.maven.apache.org/maven2/software/amazon/awssdk/sesv2/maven-metadata.xml) | 2026-11-26; [NO VERIFICADO] hasta LOTE-F3-04 |

## Observaciones para decidir
- Spring Boot 4.1.2 con Spring Modulith 2.1.1: compatibilidad comprobada en F0-06 (`mvnw verify`, 5 pruebas en verde); no hace falta subir a 2.2.0.
- Node 22 deja de recibir soporte el 2027-04-30; se propone fijar 24 LTS, que cumple «22 LTS o superior» (02 §13). Requiere ADR si el tesista lo acepta.
- TypeScript 7 y Vite 8 son versiones mayores recientes: el *build* de F0-06 las comprobó (lint, 44 pruebas, `build` y presupuesto); TS 7 no tiene API de JS, por lo que `typescript-eslint` y `openapi-typescript` usan rutas alternas (ADR pendiente).

## Reglas
- Cada fila cita su fuente oficial con enlace y la fecha de la consulta en formato AAAA-MM-DD.
- Una versión no verificada se marca [NO VERIFICADO]; no se escribe de memoria.
