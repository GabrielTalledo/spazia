-- Módulo reporting · F4 (FE-115): hallazgos, conclusiones y recomendaciones ya verificados junto a la prosa del resumen.
-- Migración aditiva; '{}' significa sin puntos. Sin índice: se lee solo por el resumen del reporte (uq_report_summary_report).

ALTER TABLE report_summary
    ADD COLUMN insights jsonb NOT NULL DEFAULT '{}'::jsonb;
