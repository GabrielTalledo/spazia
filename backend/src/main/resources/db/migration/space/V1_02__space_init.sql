-- Módulo space · data-model §3.1: space, zone, variable_catalog, space_variable, space_photo.
-- Raíz del esquema operativo: toda tabla con alcance de espacio referencia space (D-11).

CREATE TABLE space (
    space_id uuid NOT NULL,
    name text NOT NULL,
    slug text NOT NULL,
    kind text NOT NULL,
    capacity integer NOT NULL,
    timezone text NOT NULL DEFAULT 'America/Lima',
    opening_hours jsonb NOT NULL,
    color text NOT NULL,
    description text,
    boundary_geojson jsonb,
    boundary_version integer NOT NULL DEFAULT 0,
    occupancy_low numeric(3, 2) NOT NULL DEFAULT 0.40,
    occupancy_high numeric(3, 2) NOT NULL DEFAULT 0.80,
    occupancy_hysteresis numeric(3, 2) NOT NULL DEFAULT 0.05,
    public_data_enabled boolean NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space PRIMARY KEY (space_id),
    CONSTRAINT uq_space_slug UNIQUE (slug),
    CONSTRAINT ck_space_name CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT ck_space_kind CHECK (kind IN ('court', 'slab', 'park', 'pool', 'other')),
    CONSTRAINT ck_space_capacity CHECK (capacity > 0),
    CONSTRAINT ck_space_color CHECK (color ~ '^#[0-9A-Fa-f]{6}$'),
    CONSTRAINT ck_space_boundary_version CHECK (boundary_version >= 0),
    CONSTRAINT ck_space_occupancy CHECK (occupancy_low >= 0 AND occupancy_low < occupancy_high AND occupancy_high <= 1),
    CONSTRAINT ck_space_status CHECK (status IN ('draft', 'active', 'archived'))
);

CREATE TABLE zone (
    zone_id uuid NOT NULL,
    space_id uuid NOT NULL,
    name text NOT NULL,
    version integer NOT NULL,
    polygon_px jsonb NOT NULL,
    active boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_zone PRIMARY KEY (zone_id),
    CONSTRAINT fk_zone_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT uq_zone_space_id UNIQUE (space_id, zone_id),
    CONSTRAINT uq_zone_version UNIQUE (space_id, name, version),
    CONSTRAINT ck_zone_version CHECK (version >= 1)
);

CREATE TABLE variable_catalog (
    variable_id smallint NOT NULL,
    code text NOT NULL,
    unit text NOT NULL,
    valid_min real NOT NULL,
    valid_max real NOT NULL,
    precision smallint NOT NULL,
    categories jsonb NOT NULL,
    source text NOT NULL,
    CONSTRAINT pk_variable_catalog PRIMARY KEY (variable_id),
    CONSTRAINT uq_variable_catalog_code UNIQUE (code),
    CONSTRAINT ck_variable_catalog_range CHECK (valid_min < valid_max),
    CONSTRAINT ck_variable_catalog_precision CHECK (precision >= 0),
    CONSTRAINT ck_variable_catalog_source CHECK (source IN ('sensor', 'camera', 'derived'))
);

CREATE TABLE space_variable (
    space_id uuid NOT NULL,
    variable_id smallint NOT NULL,
    enabled boolean NOT NULL,
    thresholds jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_variable PRIMARY KEY (space_id, variable_id),
    CONSTRAINT fk_space_variable_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_space_variable_catalog FOREIGN KEY (variable_id) REFERENCES variable_catalog (variable_id)
);

CREATE TABLE space_photo (
    space_photo_id uuid NOT NULL,
    space_id uuid NOT NULL,
    position smallint NOT NULL,
    object_key text NOT NULL,
    thumb_key text,
    medium_key text,
    content_type text NOT NULL,
    width integer NOT NULL,
    height integer NOT NULL,
    size_bytes integer NOT NULL,
    alt_text text NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_space_photo PRIMARY KEY (space_photo_id),
    CONSTRAINT fk_space_photo_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT uq_space_photo_position UNIQUE (space_id, position),
    CONSTRAINT ck_space_photo_content_type CHECK (content_type IN ('image/jpeg', 'image/png', 'image/webp')),
    CONSTRAINT ck_space_photo_size CHECK (width > 0 AND height > 0 AND size_bytes > 0),
    CONSTRAINT ck_space_photo_status CHECK (status IN ('processing', 'ready', 'failed'))
);
