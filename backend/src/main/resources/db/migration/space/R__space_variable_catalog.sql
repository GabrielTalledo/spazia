-- Semilla repetible del catálogo técnico de variables (RF-01, SPEC-006 R40): solo catálogo, sin lugares, espacios, nodos ni personas.
-- Upsert por code: se reaplica si cambia el contenido y deja el mismo estado final si se repite.

INSERT INTO variable_catalog (variable_id, code, unit, valid_min, valid_max, precision, categories, source) VALUES
    (1, 'temperature', '°C', -10, 50, 1,
     '[{"name":"cold","max":15,"color":"#3b82f6"},{"name":"comfortable","max":28,"color":"#22c55e"},{"name":"hot","max":50,"color":"#ef4444"}]',
     'sensor'),
    (2, 'relative_humidity', '%', 0, 100, 0,
     '[{"name":"dry","max":30,"color":"#f59e0b"},{"name":"comfortable","max":70,"color":"#22c55e"},{"name":"humid","max":100,"color":"#3b82f6"}]',
     'sensor'),
    (3, 'uv_index', 'UV', 0, 16, 1,
     '[{"name":"low","max":2,"color":"#22c55e"},{"name":"moderate","max":5,"color":"#eab308"},{"name":"high","max":7,"color":"#f97316"},{"name":"very_high","max":10,"color":"#ef4444"},{"name":"extreme","max":16,"color":"#7c3aed"}]',
     'sensor'),
    (4, 'occupancy', 'people', 0, 100000, 0,
     '[{"name":"low","max":0.4,"color":"#22c55e"},{"name":"medium","max":0.8,"color":"#eab308"},{"name":"high","max":1,"color":"#ef4444"}]',
     'camera')
ON CONFLICT (code) DO UPDATE SET
    unit = EXCLUDED.unit,
    valid_min = EXCLUDED.valid_min,
    valid_max = EXCLUDED.valid_max,
    precision = EXCLUDED.precision,
    categories = EXCLUDED.categories,
    source = EXCLUDED.source;
