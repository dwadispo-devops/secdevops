-- SEC07 : file persistante de suppression des images d'ordonnance.
-- Une purge non confirmée reste disponible pour une nouvelle tentative.
CREATE TABLE reservation_image_purge_outbox (
    reservation_id UUID PRIMARY KEY REFERENCES reservations(id) ON DELETE CASCADE,
    patient_id UUID NOT NULL,
    prescription_id UUID NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    locked_until TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    last_error VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_image_purge_pending
    ON reservation_image_purge_outbox (next_attempt_at, created_at)
    WHERE completed_at IS NULL;
