-- Módulo booking · data-model §3.5: booking_policy, calendar_slot, reservation, closure, event y la purga de reservas (§5).
-- calendar_slot es la franja única de reservas, cierres y eventos: un EXCLUDE impide solapes activos por espacio (AP-11, SPEC-001 R7).

CREATE TABLE booking_policy (
    space_id uuid NOT NULL,
    slot_minutes smallint NOT NULL,
    min_minutes smallint NOT NULL,
    max_minutes smallint NOT NULL,
    max_advance_days smallint NOT NULL,
    max_active_per_user smallint NOT NULL,
    cancel_deadline_minutes smallint NOT NULL,
    no_show_release_minutes smallint NOT NULL,
    waitlist_enabled boolean NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_booking_policy PRIMARY KEY (space_id),
    CONSTRAINT fk_booking_policy_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_booking_policy_duration CHECK (slot_minutes > 0 AND min_minutes > 0 AND min_minutes <= max_minutes),
    CONSTRAINT ck_booking_policy_limits CHECK (
        max_advance_days >= 0 AND max_active_per_user > 0 AND cancel_deadline_minutes >= 0 AND no_show_release_minutes >= 0)
);

CREATE TABLE calendar_slot (
    calendar_slot_id uuid NOT NULL,
    space_id uuid NOT NULL,
    slot tstzrange NOT NULL,
    kind text NOT NULL,
    status text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_calendar_slot PRIMARY KEY (calendar_slot_id),
    CONSTRAINT uq_calendar_slot_space_id UNIQUE (space_id, calendar_slot_id),
    CONSTRAINT fk_calendar_slot_space FOREIGN KEY (space_id) REFERENCES space (space_id),
    CONSTRAINT ck_calendar_slot_slot CHECK (NOT isempty(slot) AND NOT lower_inf(slot) AND NOT upper_inf(slot)),
    CONSTRAINT ck_calendar_slot_kind CHECK (kind IN ('reservation', 'closure', 'event')),
    CONSTRAINT ck_calendar_slot_status CHECK (status IN ('active', 'cancelled', 'released')),
    CONSTRAINT ex_calendar_slot_overlap EXCLUDE USING gist (space_id WITH =, slot WITH &&) WHERE (status = 'active')
);

CREATE TABLE reservation (
    reservation_id uuid NOT NULL,
    space_id uuid NOT NULL,
    calendar_slot_id uuid NOT NULL,
    app_user_id uuid NOT NULL,
    status text NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    party_size smallint NOT NULL,
    checked_in_at timestamptz,
    cancelled_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_reservation PRIMARY KEY (reservation_id),
    CONSTRAINT uq_reservation_slot UNIQUE (calendar_slot_id),
    CONSTRAINT fk_reservation_slot FOREIGN KEY (space_id, calendar_slot_id) REFERENCES calendar_slot (space_id, calendar_slot_id),
    CONSTRAINT fk_reservation_user FOREIGN KEY (app_user_id) REFERENCES app_user (app_user_id),
    CONSTRAINT ck_reservation_status CHECK (status IN ('confirmed', 'cancelled', 'no_show', 'released', 'completed')),
    CONSTRAINT ck_reservation_party_size CHECK (party_size >= 1),
    CONSTRAINT ck_reservation_period CHECK (starts_at < ends_at)
);
CREATE INDEX ix_reservation_user ON reservation (app_user_id, status, starts_at DESC);

CREATE TABLE closure (
    closure_id uuid NOT NULL,
    space_id uuid NOT NULL,
    calendar_slot_id uuid NOT NULL,
    reason text NOT NULL,
    description text NOT NULL,
    notify_affected boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_closure PRIMARY KEY (closure_id),
    CONSTRAINT uq_closure_space_id UNIQUE (space_id, closure_id),
    CONSTRAINT uq_closure_slot UNIQUE (calendar_slot_id),
    CONSTRAINT fk_closure_slot FOREIGN KEY (space_id, calendar_slot_id) REFERENCES calendar_slot (space_id, calendar_slot_id),
    CONSTRAINT ck_closure_reason CHECK (reason IN ('maintenance', 'environmental', 'administrative'))
);

CREATE TABLE event (
    event_id uuid NOT NULL,
    space_id uuid NOT NULL,
    calendar_slot_id uuid NOT NULL,
    title text NOT NULL,
    description text NOT NULL,
    is_public boolean NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_event PRIMARY KEY (event_id),
    CONSTRAINT uq_event_slot UNIQUE (calendar_slot_id),
    CONSTRAINT fk_event_slot FOREIGN KEY (space_id, calendar_slot_id) REFERENCES calendar_slot (space_id, calendar_slot_id)
);

-- Purga por lotes de reservas con más de 12 meses (por ends_at) y de su franja (data-model §5, [SUPUESTO] por confirmar).
CREATE PROCEDURE purge_reservation(p_batch integer DEFAULT 1000)
LANGUAGE plpgsql AS $$
DECLARE
    n integer;
BEGIN
    LOOP
        WITH gone AS (
            DELETE FROM reservation
             WHERE reservation_id IN (SELECT reservation_id FROM reservation
                                       WHERE ends_at < now() - interval '12 months' LIMIT p_batch)
            RETURNING space_id, calendar_slot_id
        )
        DELETE FROM calendar_slot cs USING gone g
         WHERE cs.space_id = g.space_id AND cs.calendar_slot_id = g.calendar_slot_id;
        GET DIAGNOSTICS n = ROW_COUNT;
        EXIT WHEN n = 0;
        COMMIT;
    END LOOP;
END
$$;
SELECT spazia_schedule('spazia_purge_reservation', '13 * * * *', 'CALL public.purge_reservation()');
