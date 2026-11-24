# Políticas (`tools/policy/`)

| Archivo | Uso |
|---|---|
| `ui-terms.txt` | Términos que no pueden aparecer en los textos visibles de la interfaz |
| `ui-paths.txt` | Rutas (glob) donde viven los textos visibles |
| `secret-patterns.txt` | Patrones mínimos de secretos |
| `check_terms.py` | Aplica una lista de términos a archivos, a lo preparado, a mensajes de *commit* o a un rango |

Formato de las listas: una línea `categoría|expresión regular`; `#` inicia un comentario. Las directivas
`# @case-sensitive` y `# @mask` (en una línea propia) hacen que la lista distinga mayúsculas y que no se
imprima el texto encontrado. Una línea de interfaz se exceptúa con el marcador `permitido-termino: <motivo>`.
