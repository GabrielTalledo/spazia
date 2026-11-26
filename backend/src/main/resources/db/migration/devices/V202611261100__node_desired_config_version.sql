-- Módulo devices · versión deseada de la configuración (IUI-F1-19, RF-04): aditiva y nula, sin índice (solo se lee con la fila del nodo).
-- Permite calcular Node.config_sync sin consultar el Shadow por nodo; el Shadow sigue siendo la fuente de la configuración.
ALTER TABLE node ADD COLUMN desired_config_version integer;
