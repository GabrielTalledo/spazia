# OpenTofu · `bootstrap`

Estado remoto (almacenamiento con bloqueo) y rol de identidad federada de la CI. Se aplica una vez y rara vez cambia.

**Estado.** Estructura de F0 (variables, nombres y recursos previstos en `main.tf`); los recursos se escriben en F1 y se aplican una vez, tras la acción del tesista que habilita la cuenta.
