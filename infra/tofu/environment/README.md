# OpenTofu · `environment`

Entorno desplegable parametrizado (`prod`, `test`): red, instancia sin estado en un grupo de autoescalado con
autorreparación, base de datos administrada, CDN y alarmas. Destruir la instancia no pierde datos ni configuración.

**Estado.** Estructura de F0: encendido por fases con `power_on` (apagar es destruir este conjunto; la base toma instantánea final), perfiles de base con `db_mode` (`rds` = P2, `container` = P1) y `db_multi_az` (P3), CDN con `cdn_pricing_mode` (`pay_as_you_go` por defecto), `waf_enabled` y red con subredes privadas para la base. Los recursos se escriben en F1; nunca se aplica sin orden del tesista.
