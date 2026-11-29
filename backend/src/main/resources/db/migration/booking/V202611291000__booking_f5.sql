-- Módulo booking · F5 (SPEC-025 §2.3 y SPEC-028 §2.3, LOTE-F5-01): cupo e inscripción a eventos, series de reserva,
-- lista de espera con oferta, liberación por ausencia y motivo de cancelación. Migración aditiva sobre V1_07.
-- INV-04: ex_calendar_slot_overlap no cambia; la oferta de franja suma su propia exclusión y la serie crea reservas
-- que pasan por la misma franja única. Las FK compuestas (space_id, …) impiden referencias entre espacios (D-11).

-- Cupo del evento: nulo = sin cupo (no cero). registered_count y held_count son los contadores que se actualizan con
-- un UPDATE condicionado; ck_event_capacity es la segunda barrera ante la concurrencia.
ALTER TABLE event
    ADD COLUMN capacity integer,
    ADD COLUMN registration_open boolean NOT NULL DEFAULT true,
    ADD COLUMN registered_count integer NOT NULL DEFAULT 0,
    ADD COLUMN held_count integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT uq_event_space_id UNIQUE (space_id, event_id),
    ADD CONSTRAINT ck_event_capacity_range CHECK (capacity IS NULL OR capacity BETWEEN 1 AND 10000),
    ADD CONSTRAINT ck_event_counts CHECK (registered_count >= 0 AND held_count >= 0),
    ADD CONSTRAINT ck_event_capacity CHECK (capacity IS NULL OR registered_count + held_count <= capacity);

CREATE TABLE event_registration (
    registration_id uuid NOT NULL,
    event_id uuid NOT NULL,
    space_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    status text NOT NULL,
    registered_at timestamptz NOT NULL DEFAULT now(),
    cancelled_at timestamptz,
    CONSTRAINT pk_event_registration PRIMARY KEY (registration_id),
    CONSTRAINT fk_event_registration_event FOREIGN KEY (space_id, event_id) REFERENCES event (space_id, event_id),
    CONSTRAINT fk_event_registration_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_event_registration_status CHECK (status IN ('registered', 'cancelled')),
    CONSTRAINT ck_event_registration_cancelled CHECK ((status = 'cancelled') = (cancelled_at IS NOT NULL))
);
-- Una inscripción vigente por persona y evento (R2); la cancelada no impide volver a inscribirse.
CREATE UNIQUE INDEX uq_event_registration_active ON event_registration (event_id, app_user_id) WHERE status = 'registered';
-- Consulta: «mis inscripciones» de la persona.
CREATE INDEX ix_event_registration_user ON event_registration (app_user_id, registered_at DESC);

CREATE TABLE reservation_series (
    series_id uuid NOT NULL,
    space_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    by_weekday smallint[] NOT NULL,
    interval_weeks smallint NOT NULL,
    start_time time NOT NULL,
    duration_minutes integer NOT NULL,
    first_date date NOT NULL,
    until_date date NOT NULL,
    timezone text NOT NULL DEFAULT 'America/Lima',
    party_size integer,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    cancelled_at timestamptz,
    CONSTRAINT pk_reservation_series PRIMARY KEY (series_id),
    CONSTRAINT uq_reservation_series_space_id UNIQUE (space_id, series_id),
    CONSTRAINT fk_reservation_series_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_reservation_series_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_reservation_series_weekday CHECK (
        cardinality(by_weekday) BETWEEN 1 AND 7 AND by_weekday <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[]),
    CONSTRAINT ck_reservation_series_interval CHECK (interval_weeks BETWEEN 1 AND 4),
    CONSTRAINT ck_reservation_series_duration CHECK (duration_minutes > 0),
    CONSTRAINT ck_reservation_series_period CHECK (until_date >= first_date AND until_date - first_date <= 182),
    CONSTRAINT ck_reservation_series_party CHECK (party_size IS NULL OR party_size >= 1),
    CONSTRAINT ck_reservation_series_status CHECK (status IN ('active', 'cancelled', 'finished')),
    CONSTRAINT ck_reservation_series_cancelled CHECK ((status = 'cancelled') = (cancelled_at IS NOT NULL))
);
CREATE INDEX ix_reservation_series_user ON reservation_series (app_user_id, created_at DESC);

-- Motivo de cancelación (SPEC-028 §2.3, DLT-047) y liberación (R14). 'released' ya existía para las reservas que libera
-- un cierre (FE-13): esas llevan release_reason 'closure' y las de ausencia, 'no_show'. Las filas previas se completan.
ALTER TABLE reservation
    ADD COLUMN series_id uuid,
    ADD COLUMN released_at timestamptz,
    ADD COLUMN release_reason text,
    ADD COLUMN cancel_reason text;
UPDATE reservation SET released_at = COALESCE(cancelled_at, ends_at), release_reason = 'closure'
 WHERE status = 'released' AND released_at IS NULL;
ALTER TABLE reservation
    ADD CONSTRAINT fk_reservation_series FOREIGN KEY (space_id, series_id) REFERENCES reservation_series (space_id, series_id),
    ADD CONSTRAINT ck_reservation_release_reason CHECK (release_reason IS NULL OR release_reason IN ('no_show', 'closure')),
    -- Unidireccional: los datos y llamadores previos a F5 marcan 'released' sin fecha ni motivo; el código F5 los llena.
    ADD CONSTRAINT ck_reservation_released CHECK (status = 'released' OR (released_at IS NULL AND release_reason IS NULL)),
    ADD CONSTRAINT ck_reservation_cancel_reason CHECK (cancel_reason IS NULL OR char_length(cancel_reason) <= 200);
CREATE INDEX ix_reservation_series ON reservation (series_id) WHERE series_id IS NOT NULL;

-- Una fila por fecha de la serie. Se borra con su reserva al purgarla (purge_reservation, 12 meses).
CREATE TABLE reservation_series_occurrence (
    series_id uuid NOT NULL,
    occurs_on date NOT NULL,
    space_id uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    status text NOT NULL,
    reservation_id uuid,
    conflict_code text,
    CONSTRAINT pk_reservation_series_occurrence PRIMARY KEY (series_id, occurs_on),
    CONSTRAINT uq_reservation_series_occurrence_reservation UNIQUE (reservation_id),
    CONSTRAINT fk_reservation_series_occurrence_series FOREIGN KEY (space_id, series_id)
        REFERENCES reservation_series (space_id, series_id),
    CONSTRAINT fk_reservation_series_occurrence_reservation FOREIGN KEY (reservation_id)
        REFERENCES reservation (reservation_id) ON DELETE CASCADE,
    CONSTRAINT ck_reservation_series_occurrence_period CHECK (starts_at < ends_at),
    CONSTRAINT ck_reservation_series_occurrence_status CHECK (status IN ('pending', 'created', 'conflict', 'cancelled')),
    CONSTRAINT ck_reservation_series_occurrence_created CHECK ((status = 'created') = (reservation_id IS NOT NULL)),
    CONSTRAINT ck_reservation_series_occurrence_conflict CHECK ((status = 'conflict') = (conflict_code IS NOT NULL))
);
-- Consulta: la tarea reservation_series toma las ocurrencias pendientes por fecha.
CREATE INDEX ix_reservation_series_occurrence_pending ON reservation_series_occurrence (status, starts_at) WHERE status = 'pending';

ALTER TABLE booking_policy
    ADD COLUMN check_in_required boolean NOT NULL DEFAULT false,
    ADD COLUMN waitlist_offer_minutes integer NOT NULL DEFAULT 30,
    ADD CONSTRAINT ck_booking_policy_waitlist_offer CHECK (waitlist_offer_minutes BETWEEN 5 AND 1440);

-- Lista de espera de un evento (event_id) o de una franja (slot); exactamente uno de los dos.
CREATE TABLE waitlist_entry (
    waitlist_entry_id uuid NOT NULL,
    space_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    event_id uuid,
    slot tstzrange,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    offered_at timestamptz,
    offer_expires_at timestamptz,
    reservation_id uuid,
    event_registration_id uuid,
    CONSTRAINT pk_waitlist_entry PRIMARY KEY (waitlist_entry_id),
    CONSTRAINT fk_waitlist_entry_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT fk_waitlist_entry_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT fk_waitlist_entry_event FOREIGN KEY (space_id, event_id) REFERENCES event (space_id, event_id),
    CONSTRAINT fk_waitlist_entry_reservation FOREIGN KEY (reservation_id) REFERENCES reservation (reservation_id) ON DELETE SET NULL,
    CONSTRAINT fk_waitlist_entry_registration FOREIGN KEY (event_registration_id)
        REFERENCES event_registration (registration_id) ON DELETE SET NULL,
    CONSTRAINT ck_waitlist_entry_target CHECK ((event_id IS NULL) <> (slot IS NULL)),
    CONSTRAINT ck_waitlist_entry_slot CHECK (slot IS NULL OR (NOT isempty(slot) AND NOT lower_inf(slot) AND NOT upper_inf(slot))),
    CONSTRAINT ck_waitlist_entry_status CHECK (status IN ('waiting', 'offered', 'accepted', 'expired', 'left')),
    CONSTRAINT ck_waitlist_entry_offer CHECK ((status = 'offered') = (offer_expires_at IS NOT NULL AND offered_at IS NOT NULL)),
    -- Una oferta por franja a la vez: dos personas no pueden tener ofrecida la misma hora (INV-04).
    CONSTRAINT ex_waitlist_entry_offer EXCLUDE USING gist (space_id WITH =, slot WITH &&) WHERE (status = 'offered')
);
CREATE UNIQUE INDEX uq_waitlist_entry_event_user ON waitlist_entry (app_user_id, event_id)
    WHERE event_id IS NOT NULL AND status IN ('waiting', 'offered');
CREATE UNIQUE INDEX uq_waitlist_entry_slot_user ON waitlist_entry (app_user_id, space_id, slot)
    WHERE slot IS NOT NULL AND status IN ('waiting', 'offered');
-- Consulta: orden de llegada (FIFO) de las entradas en espera del espacio.
CREATE INDEX ix_waitlist_entry_fifo ON waitlist_entry (space_id, created_at) WHERE status = 'waiting';
-- Consulta: la tarea waitlist_offers vence las ofertas por hora de vencimiento.
CREATE INDEX ix_waitlist_entry_offer_expiry ON waitlist_entry (offer_expires_at) WHERE status = 'offered';
CREATE INDEX ix_waitlist_entry_user ON waitlist_entry (app_user_id, created_at DESC);
