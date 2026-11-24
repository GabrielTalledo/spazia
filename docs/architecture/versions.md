# Versiones de los componentes

Registro de la versión fijada de cada componente, con su fuente oficial y la fecha en que se verificó. La completa F0: el responsable de infraestructura consulta en F0 la última versión estable de cada dependencia en su documentación oficial y la anota aquí. Una versión solo cambia mediante una ADR (`docs/adr/`).

| Componente | Versión | Fuente oficial | Fecha de verificación |
|---|---|---|---|

**Estado.** Sin filas hasta F0.

## Componentes cuya versión debe fijar F0

El diseño (06 §3) nombra estos componentes; los números que se indican son los únicos que el diseño fija y no sustituyen la verificación de F0.

- Java 21 (LTS).
- Spring Modulith 2.1.1.
- PostgreSQL 18.
- React 19.
- Node.js 22 LTS o superior (interfaz, Playwright y escenarios de aceptación `*.spec.ts`).
- Python 3 en el nodo (versión menor pendiente de F0).
- OpenTofu (versión pendiente de F0).
- Pendiente de F0: el resto de dependencias del núcleo, de la interfaz, del nodo, de las funciones y de la infraestructura (Spring Boot, Vite, Tailwind, shadcn/ui, herramientas de prueba y de formato, acciones de la CI).

## Reglas

- Cada fila cita su fuente oficial con enlace y la fecha de la consulta en formato AAAA-MM-DD.
- Una versión no verificada se deja fuera de la tabla; no se escribe de memoria.
