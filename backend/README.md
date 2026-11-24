# Núcleo (`backend/`)

Aplicación de nube en Java 21 con Spring Boot y Spring Modulith. El paquete raíz es
`pe.edu.pucp.tesis.spazia` y cada módulo de dominio es un subpaquete directo con su propio `README.md`:

`space` · `devices` · `telemetry` · `occupancy` · `alerting` · `recommendation` · `booking` · `notification` ·
`reporting` · `scheduling` · `assistant` · `operations` · `integration` · `identity` · `audit` · `shared`.

Las fronteras entre módulos se verifican en cada compilación. Los comandos de compilación y prueba se
documentan aquí cuando el proyecto de Maven se crea.

**Estado.** Solo la estructura de paquetes; sin código todavía.
