package ma.medidispo.pharmacy_service.reservation;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static ma.medidispo.pharmacy_service.reservation.ReservationDtos.*;

@Repository
public class ReservationRepository {
    private final JdbcTemplate jdbc;
    public ReservationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    // Une réservation ACTIVE dont l'heure est dépassée est déjà présentée comme EXPIREE (RG03).
    private static final String SELECT = """
        SELECT s.id, s.request_id, s.pharmacy_id, p.name AS pharmacy_name, s.pickup_code,
               CASE WHEN s.status = 'ACTIVE' AND s.expires_at <= now() THEN 'EXPIREE' ELSE s.status END AS status,
               s.price, s.created_at, s.expires_at
        FROM reservations s JOIN pharmacies p ON p.id = s.pharmacy_id
        """;
    private static final RowMapper<Reservation> MAPPER = (rs, n) -> new Reservation(
        rs.getObject("id", UUID.class), rs.getObject("request_id", UUID.class), rs.getObject("pharmacy_id", UUID.class),
        rs.getString("pharmacy_name"), rs.getString("pickup_code"), rs.getString("status"), rs.getBigDecimal("price"),
        rs.getObject("created_at", OffsetDateTime.class), rs.getObject("expires_at", OffsetDateTime.class));

    /** RG04 : sérialise les réservations d'un même patient (verrou libéré à la fin de la transaction). */
    public void lockPatient(UUID patient) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", (ResultSetExtractor<Void>) rs -> null, patient.toString());
    }

    public int expireDue() {
        // SEC07 : changement de statut, notification et mise en file de purge dans une même instruction SQL.
        return jdbc.queryForObject("""
            WITH expirees AS (
                UPDATE reservations
                SET status = 'EXPIREE'
                WHERE status = 'ACTIVE' AND expires_at <= now()
                RETURNING id AS reservation_id, patient_id, request_id
            ),
            notifications_creees AS (
                INSERT INTO notifications (user_id, type, title, message, link)
                SELECT patient_id, 'RESERVATION_EXPIREE', 'Réservation expirée',
                       'Votre code de retrait n''a pas été utilisé dans les deux heures. Vous pouvez réserver à nouveau.',
                       '/suivi-demande/' || request_id
                FROM expirees
                RETURNING user_id
            ),
            purges_creees AS (
                INSERT INTO reservation_image_purge_outbox
                    (reservation_id, patient_id, prescription_id)
                SELECT e.reservation_id, e.patient_id, a.prescription_id
                FROM expirees e
                JOIN availability_requests a ON a.id = e.request_id
                WHERE a.prescription_id IS NOT NULL
                ON CONFLICT (reservation_id) DO NOTHING
                RETURNING reservation_id
            )
            SELECT count(*) FROM expirees
            """, Integer.class);
    }

    public boolean requestBelongs(UUID patient, UUID request) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM availability_requests WHERE id = ? AND patient_id = ?",
            Integer.class, request, patient);
        return n != null && n > 0;
    }

    public Optional<BigDecimal> availablePrice(UUID request, UUID pharmacy) {
        return jdbc.query("""
            SELECT price FROM availability_request_pharmacies
            WHERE request_id = ? AND pharmacy_id = ? AND status = 'AVAILABLE'
            """, (rs, n) -> rs.getBigDecimal(1), request, pharmacy).stream().findFirst();
    }

    public boolean activeForRequest(UUID request) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM reservations WHERE request_id = ? AND status = 'ACTIVE'",
            Integer.class, request);
        return n != null && n > 0;
    }

    public int activeCount(UUID patient) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM reservations WHERE patient_id = ? AND status = 'ACTIVE'",
            Integer.class, patient);
        return n == null ? 0 : n;
    }

    public boolean codeTaken(UUID pharmacy, String code) {
        Integer n = jdbc.queryForObject(
            "SELECT count(*) FROM reservations WHERE pharmacy_id = ? AND pickup_code = ? AND status = 'ACTIVE'",
            Integer.class, pharmacy, code);
        return n != null && n > 0;
    }

    public UUID insert(UUID request, UUID pharmacy, UUID patient, String code, BigDecimal price, int validiteSecondes) {
        return jdbc.queryForObject("""
            INSERT INTO reservations (request_id, pharmacy_id, patient_id, pickup_code, price, expires_at)
            VALUES (?, ?, ?, ?, ?, now() + (?::integer * interval '1 second'))
            RETURNING id
            """, UUID.class, request, pharmacy, patient, code, price, validiteSecondes);
    }

    public Optional<Reservation> find(UUID id) {
        return jdbc.query(SELECT + " WHERE s.id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<Reservation> latest(UUID patient, UUID request) {
        return jdbc.query(SELECT + " WHERE s.patient_id = ? AND s.request_id = ? ORDER BY s.created_at DESC LIMIT 1",
            MAPPER, patient, request).stream().findFirst();
    }

    /** Annule atomiquement une réservation active et encore valide pour son patient. */
    public Optional<Reservation> cancel(UUID patient, UUID request, UUID reservationId) {
        String sql = """
            WITH annulee AS (
                UPDATE reservations
                SET status = 'ANNULEE'
                WHERE id = ?
                  AND request_id = ?
                  AND patient_id = ?
                  AND status = 'ACTIVE'
                  AND expires_at > now()
                RETURNING id, request_id, pharmacy_id, pickup_code, status, price, created_at, expires_at
            )
            SELECT a.id, a.request_id, a.pharmacy_id, p.name AS pharmacy_name, a.pickup_code,
                   a.status, a.price, a.created_at, a.expires_at
            FROM annulee a
            JOIN pharmacies p ON p.id = a.pharmacy_id
            """;
        return jdbc.query(sql, MAPPER, reservationId, request, patient).stream().findFirst();
    }

    /** Vérifie uniquement les trois identifiants métier, sans exposer cette information à l'appelant. */
    public boolean belongsToPatientAndRequest(UUID reservationId, UUID request, UUID patient) {
        Boolean belongs = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM reservations
                WHERE id = ? AND request_id = ? AND patient_id = ?
            )
            """, Boolean.class, reservationId, request, patient);
        return Boolean.TRUE.equals(belongs);
    }

    /**
     * Recherche d'une réservation active pour une pharmacie et un code donnés (US13).
     * Vérifie en SQL que la pharmacie appartient au pharmacien connecté (p.owner_user_id = ?).
     * Le code doit être actif et non expiré (s.status = 'ACTIVE' AND s.expires_at > now()).
     */
    public record ActiveReservationEntity(UUID id, UUID requestId, String code, OffsetDateTime expiresAt, BigDecimal price) {}

    public Optional<ActiveReservationEntity> findActiveForPickup(UUID ownerUserId, UUID pharmacyId, String code) {
        String sql = """
            SELECT s.id, s.request_id, s.pickup_code, s.expires_at, s.price
            FROM reservations s
            JOIN pharmacies p ON p.id = s.pharmacy_id
            WHERE s.pharmacy_id = ?
              AND p.owner_user_id = ?
              AND s.pickup_code = ?
              AND s.status = 'ACTIVE'
              AND s.expires_at > now()
            """;
        return jdbc.query(sql, (rs, n) -> new ActiveReservationEntity(
            rs.getObject("id", UUID.class),
            rs.getObject("request_id", UUID.class),
            rs.getString("pickup_code"),
            rs.getObject("expires_at", OffsetDateTime.class),
            rs.getBigDecimal("price")
        ), pharmacyId, ownerUserId, code).stream().findFirst();
    }

    /** Récupère la liste des médicaments d'une demande pour l'affichage au pharmacien. */
    public List<MedicationItem> findItemsForRequest(UUID requestId) {
        String sql = """
            SELECT medication_name, quantity
            FROM availability_request_items
            WHERE request_id = ?
            ORDER BY id
            """;
        return jdbc.query(sql, (rs, n) -> new MedicationItem(
            rs.getString("medication_name"),
            rs.getInt("quantity")
        ), requestId);
    }

    /**
     * Valide le retrait de manière atomique en base (US13).
     * Vérifie la propriété de la pharmacie et que la réservation est toujours ACTIVE et non expirée.
     * Met à jour status = 'RETIREE' et picked_up_at = now().
     * RETURNING id, request_id, patient_id, picked_up_at.
     */
    public record ValidatedPickup(UUID id, UUID requestId, UUID patientId, OffsetDateTime pickedUpAt) {}

    public Optional<ValidatedPickup> markAsPickedUp(UUID ownerUserId, UUID pharmacyId, UUID reservationId) {
        String sql = """
            UPDATE reservations s
            SET status = 'RETIREE',
                picked_up_at = now()
            FROM pharmacies p
            WHERE s.id = ?
              AND s.pharmacy_id = ?
              AND p.id = s.pharmacy_id
              AND p.owner_user_id = ?
              AND s.status = 'ACTIVE'
              AND s.expires_at > now()
            RETURNING s.id, s.request_id, s.patient_id, s.picked_up_at
            """;
        return jdbc.query(sql, (rs, n) -> new ValidatedPickup(
            rs.getObject("id", UUID.class),
            rs.getObject("request_id", UUID.class),
            rs.getObject("patient_id", UUID.class),
            rs.getObject("picked_up_at", OffsetDateTime.class)
        ), reservationId, pharmacyId, ownerUserId).stream().findFirst();
    }

    /**
     * Vérifie si la réservation est déjà retirée dans la pharmacie du pharmacien,
     * pour pouvoir renvoyer un statut 409 Conflict approprié sans fuite d'information.
     */
    public boolean isAlreadyPickedUp(UUID ownerUserId, UUID pharmacyId, UUID reservationId) {
        String sql = """
            SELECT count(*)
            FROM reservations s
            JOIN pharmacies p ON p.id = s.pharmacy_id
            WHERE s.id = ?
              AND s.pharmacy_id = ?
              AND p.owner_user_id = ?
              AND s.status = 'RETIREE'
            """;
        Integer count = jdbc.queryForObject(sql, Integer.class, reservationId, pharmacyId, ownerUserId);
        return count != null && count > 0;
    }

    /**
     * Retrouve l'éventuel prescription_id lié à la demande de disponibilité (US13 - RG06).
     * Renvoie Optional.empty() si prescription_id est NULL (saisie manuelle sans photo).
     */
    public Optional<UUID> findPrescriptionId(UUID requestId) {
        String sql = "SELECT prescription_id FROM availability_requests WHERE id = ?";
        return jdbc.query(sql, (rs, n) -> rs.getObject("prescription_id", UUID.class), requestId)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    /** Tâche de purge créée dans la même transaction que la validation du retrait. */
    public void enqueueImagePurge(UUID reservationId, UUID patientId, UUID requestId) {
        jdbc.update("""
            INSERT INTO reservation_image_purge_outbox
                (reservation_id, patient_id, prescription_id)
            SELECT ?, ?, prescription_id
            FROM availability_requests
            WHERE id = ? AND prescription_id IS NOT NULL
            ON CONFLICT (reservation_id) DO NOTHING
            """, reservationId, patientId, requestId);
    }

    public record PendingImagePurge(UUID reservationId, UUID patientId, UUID prescriptionId) {}

    /**
     * Réserve atomiquement un lot de purges à traiter.
     * Le verrou expire après deux minutes si le processus s'arrête brutalement.
     */
    public List<PendingImagePurge> claimDueImagePurges(int limit) {
        return jdbc.query("""
            WITH candidates AS (
                SELECT reservation_id
                FROM reservation_image_purge_outbox
                WHERE completed_at IS NULL
                  AND next_attempt_at <= now()
                  AND (locked_until IS NULL OR locked_until < now())
                ORDER BY next_attempt_at, created_at
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE reservation_image_purge_outbox p
            SET locked_until = now() + interval '2 minutes'
            FROM candidates c
            WHERE p.reservation_id = c.reservation_id
            RETURNING p.reservation_id, p.patient_id, p.prescription_id
            """, (rs, n) -> new PendingImagePurge(
                rs.getObject("reservation_id", UUID.class),
                rs.getObject("patient_id", UUID.class),
                rs.getObject("prescription_id", UUID.class)
            ), limit);
    }

    public void markImagePurgeCompleted(UUID reservationId) {
        jdbc.update("""
            UPDATE reservation_image_purge_outbox
            SET completed_at = COALESCE(completed_at, now()),
                locked_until = NULL,
                last_error = NULL
            WHERE reservation_id = ?
            """, reservationId);
    }

    /** Réessaie une minute plus tard ; seul le type d'erreur est conservé, jamais son contenu. */
    public void recordImagePurgeFailure(UUID reservationId, String errorType) {
        jdbc.update("""
            UPDATE reservation_image_purge_outbox
            SET attempts = attempts + 1,
                next_attempt_at = now() + interval '1 minute',
                locked_until = NULL,
                last_error = ?
            WHERE reservation_id = ? AND completed_at IS NULL
            """, errorType, reservationId);
    }
}
