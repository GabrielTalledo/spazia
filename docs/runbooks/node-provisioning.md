# Alta idempotente de nodos

Procedimiento de `scripts/provision-node` (SPEC-006 R36, 06 §9, LOTE-F1-08). Registra nodos, crea su *Thing* y su
certificado, y los asigna a un espacio. Una segunda corrida con la misma semilla no crea nada.

## Quién y con qué
- Solo `dev-infra` o el orquestador, con el perfil `aws-deploy`; queda registro en la bitácora. Nunca con el rol de la
  instancia, que no tiene estos permisos.
- Dependencia: `pip install --require-hashes -r edge/requirements-enroll.txt` (incluye `boto3`).
- Variables: `SPAZIA_ADMIN_SESSION` (sesión de administrador; si falta, el script termina con código 2 y no muta nada),
  `SPAZIA_API_URL` (URL de la API) y `AWS_REGION`. Nunca van en un archivo versionado ni se imprimen.

## Semilla
Archivo local no versionado (`.dev/seed/`): `{"nodes":[{"seed_key","space_id","emulated"}]}`. Campos opcionales:
`hardware_model` y `has_camera`. `seed_key` es la identidad estable del nodo entre corridas.

## Pasos (por nodo)
Orden: `seed_key` → `registerNode` → *Thing* → certificado → política → `assignNode`.
1. Busca el *Thing* por el atributo `seed_key`. Si existe, reutiliza su nombre como `node_id`.
2. Si no existe, llama `registerNode` (`is_emulated = true` cuando corresponde) y crea el *Thing* con ese nombre, el
   tipo `tesis-spazia-<entorno>-node` y el atributo `seed_key`.
3. Si el *Thing* no tiene certificado, crea uno, adjunta la política `tesis-spazia-<entorno>-node` y lo asocia. La
   clave privada se escribe solo en `--key-dir/<thing>.key` con permisos 0600, fuera del repositorio, y nunca se
   sobrescribe (si existe, se escribe otro archivo con el prefijo del certificado).
4. Si la asignación vigente difiere del `space_id` de la semilla, llama `assignNode`.

```
python scripts/provision-node --seed-file .dev/seed/nodes.json --key-dir <carpeta fuera del repo> --env prod
```
La salida tiene a lo sumo 10 líneas, una por nodo (`seed_key: nodo acciones` o `sin cambios`), sin claves ni sesión.

## Permisos por nodo
La política es común, pero limita cada conexión a los tópicos y al *Shadow* de su propio `ThingName`
(`${iot:Connection.Thing.ThingName}`, SPEC-007): los permisos efectivos son por nodo (RNF-12, INV-06). Si se exige un
documento por nodo, es un cambio por `procesos/cambio.md`.

## Comprobación
- Segunda corrida: todas las líneas dicen `sin cambios` (0 *things*, certificados ni asignaciones nuevos).
- `python -X utf8 scripts/test_provision_node.py` y `python -X utf8 scripts/ci/test_secret_patterns.py` en verde. El
  doble de las pruebas se activa con `SPAZIA_PROVISION_DOUBLE=<archivo.json>` y no usa red ni credenciales.
- En el repositorio y en la salida no debe haber claves privadas.

## Qué se verifica en `prod` (tarea 9) y estado
Alta de 3 nodos emulados, segunda corrida sin cambios, 30 min de cadena real, y la prueba de 03 L2174: el nodo A
publica en el tópico del B y la cola recibe 0 mensajes. Todo ello **sigue [NO VERIFICADO]**: depende de LOTE-F1-06 y
de una ventana de `prod` confirmada (DLT-038, propuesto). Hasta entonces solo se probó con dobles.

## Cómo deshacer
Por nodo: desasociar y desactivar el certificado, desadjuntar la política, borrar el *Thing* y borrar la clave local.
Toda acción destructiva se confirma con el tesista y se anota en la bitácora.

## Problema abierto
La API exige `thing_name = node_id`, pero el *Thing* se crea con el `node_id` que devuelve `registerNode`: queda por
decidir si el cliente genera el UUID o LOTE-F1-06 lo relaja. Bloquea la alta contra la API real, no contra el doble.
