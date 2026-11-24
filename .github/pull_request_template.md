## Qué cambia
<!-- Una o dos frases: qué hace este cambio y por qué. -->

## Especificación y requisitos
- SPEC: SPEC-###
- Requisitos (FE, RF, RNF, INV): FE-### ·
- Nivel de exigencia: A / B

## Verificación
<!-- Comando ejecutado y extracto del resultado. Una corrección muestra su prueba fallando sin el arreglo. -->
- [ ] `python tools/verify/verify.py quick`
- [ ] Pruebas del módulo afectado
- [ ] Sin pruebas borradas ni desactivadas (si las hay, la línea «Decisión:» está citada en el commit)

## Evidencia
<!-- Filas EV-### y capturas FIG-### que produce este cambio; «ninguna» si no corresponde. -->

## Documentos tocados
- [ ] Página del módulo en `docs/guide/modules/`
- [ ] Contratos en `contracts/` (con sus ejemplos validados)
- [ ] ADR en `docs/adr/` si hay una decisión de arquitectura
- [ ] Runbook en `docs/runbooks/` si cambia la operación

## Lista de control
- [ ] Interfaz sin identificadores, siglas internas ni rótulos de prueba
- [ ] Idioma por capa: interfaz y documentación en español; código y recursos en inglés
- [ ] Sin secretos ni datos personales
