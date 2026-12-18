package ma.medidispo.pharmacy_service.reservation;

import ma.medidispo.pharmacy_service.review.PrescriptionClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import static org.springframework.http.HttpStatus.*;
import static ma.medidispo.pharmacy_service.reservation.ReservationDtos.*;

@Service
public class ReservationService {
    /** RG03 : le code de retrait est valable 2 h. */
    static final Duration VALIDITE = Duration.ofHours(2);
    /** RG04 : au plus 3 réservations actives par patient. */
    static final int MAX_ACTIVES = 3;

    /** Format du code de retrait : exactement 6 caractères de l'alphabet PickupCodeGenerator. */
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-HJ-NP-Z2-9]{6}$");

    private final ReservationRepository repository;
    private final PickupCodeGenerator codes;

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

    private final ma.medidispo.pharmacy_service.notification.NotificationService notifications;
    private final PrescriptionClient prescriptionClient;

    public ReservationService(ma.medidispo.pharmacy_service.notification.NotificationService notifications,
                              ReservationRepository repository,
                              PickupCodeGenerator codes,
                              PrescriptionClient prescriptionClient) {
        this.notifications = notifications;
        this.repository = repository;
        this.codes = codes;
        this.prescriptionClient = prescriptionClient;
    }

    @Transactional
    public Reservation reserve(UUID patient, UUID request, UUID pharmacy) {
        repository.lockPatient(patient);
        repository.expireDue();
        // Même 404 pour une demande absente ou appartenant à un autre patient.
        if (!repository.requestBelongs(patient, request))
            throw new ResponseStatusException(NOT_FOUND, "Demande introuvable");
        BigDecimal price = repository.availablePrice(request, pharmacy)
            .orElseThrow(() -> new ResponseStatusException(CONFLICT,
                "Cette pharmacie n'a pas confirmé la disponibilité de vos médicaments."));
        if (repository.activeForRequest(request))
            throw new ResponseStatusException(CONFLICT, "Une réservation est déjà active pour cette demande.");
        if (repository.activeCount(patient) >= MAX_ACTIVES)
            throw new ResponseStatusException(CONFLICT, "Vous avez déjà " + MAX_ACTIVES
                + " réservations actives : retirez-en une ou attendez son expiration.");
        UUID id = repository.insert(request, pharmacy, patient, codeLibre(pharmacy), price, (int) VALIDITE.toSeconds());
        notifications.reservation(id); // US14
        return repository.find(id).orElseThrow();
    }

    private String codeLibre(UUID pharmacy) {
        for (int essai = 0; essai < 10; essai++) {
            String code = codes.next();
            if (!repository.codeTaken(pharmacy, code)) return code;
        }
        throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Impossible de générer un code de retrait, réessayez.");
    }

    public Reservation current(UUID patient, UUID request) {
        if (!repository.requestBelongs(patient, request))
            throw new ResponseStatusException(NOT_FOUND, "Demande introuvable");
        return repository.latest(patient, request)
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Aucune réservation pour cette demande"));
    }

    /** Annule une réservation appartenant au patient pour cette demande. */
    @Transactional
    public Reservation cancel(UUID patient, UUID request, UUID reservationId) {
        var cancelled = repository.cancel(patient, request, reservationId);
        if (cancelled.isPresent()) return cancelled.get();

        if (repository.belongsToPatientAndRequest(reservationId, request, patient)) {
            throw new ResponseStatusException(CONFLICT, "Cette réservation ne peut plus être annulée.");
        }
        throw new ResponseStatusException(NOT_FOUND, "Réservation introuvable");
    }

    /**
     * Recherche d'une réservation active pour le pharmacien (US13).
     * Normalise le code (trim + majuscules) et valide le format.
     * En cas de code invalide (format), renvoie 400.
     * En cas de code introuvable/expiré/autre pharmacie, renvoie une 404 uniforme.
     */
    public PickupView lookupPickup(UUID ownerUserId, UUID pharmacyId, String rawCode) {
        String normalizedCode = normalizeCode(rawCode);
        if (!CODE_PATTERN.matcher(normalizedCode).matches()) {
            throw new ResponseStatusException(BAD_REQUEST, "Format de code de retrait invalide (6 caractères attendus)");
        }

        var entity = repository.findActiveForPickup(ownerUserId, pharmacyId, normalizedCode)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Réservation introuvable ou expirée"));

        List<MedicationItem> items = repository.findItemsForRequest(entity.requestId());
        return new PickupView(entity.id(), entity.code(), entity.expiresAt(), entity.price(), items);
    }

    /**
     * Valide le retrait d'une réservation par le pharmacien (US13).
     * UPDATE atomique en base avec vérification de propriété et non-expiration.
     * Si déjà retirée dans cette même pharmacie : 409 Conflict.
     * Sinon si introuvable, expirée ou autre pharmacie : 404 Not Found.
     * Renvoie ValidatedPickup (id, requestId, patientId, pickedUpAt) pour permettre
     * l'orchestration de la purge d'image hors transaction par le contrôleur.
     */
    @Transactional
    public ReservationRepository.ValidatedPickup validatePickup(UUID ownerUserId, UUID pharmacyId, UUID reservationId) {
        var validated = repository.markAsPickedUp(ownerUserId, pharmacyId, reservationId);
        if (validated.isPresent()) {
            // La tâche de purge est persistée dans la transaction du retrait.
            repository.enqueueImagePurge(
                validated.get().id(), validated.get().patientId(), validated.get().requestId());
            notifications.retrait(validated.get().id()); // US14
            return validated.get();
        }

        // Si l'update atomique n'a touché aucune ligne, vérifier si elle a déjà été retirée dans cette pharmacie
        if (repository.isAlreadyPickedUp(ownerUserId, pharmacyId, reservationId)) {
            throw new ResponseStatusException(CONFLICT, "Cette réservation a déjà été retirée");
        }

        // Sinon, même 404 uniforme (introuvable, expirée, ou pharmacie non propriétaire)
        throw new ResponseStatusException(NOT_FOUND, "Réservation introuvable ou expirée");
    }

    private String normalizeCode(String code) {
        return code == null ? "" : code.trim().toUpperCase();
    }

    /** RG03 : sans retrait dans les deux heures, la réservation passe à EXPIREE. */
    @Scheduled(fixedDelayString = "${reservation.expiration.delai-ms:60000}")
    public void expirer() {
        repository.expireDue();
    }

    /**
     * SEC07 : traite les purges en attente, y compris celles créées après expiration.
     * L'appel HTTP est effectué hors transaction ; une panne laisse la tâche réessayable.
     */
    @Scheduled(fixedDelayString = "${reservation.image-purge.retry-delay-ms:60000}")
    public void retryPendingImagePurges() {
        for (var purge : repository.claimDueImagePurges(50)) {
            try {
                prescriptionClient.purgeImage(purge.patientId(), purge.prescriptionId());
                repository.markImagePurgeCompleted(purge.reservationId());
            } catch (Exception ex) {
                repository.recordImagePurgeFailure(
                    purge.reservationId(), ex.getClass().getSimpleName());
                log.warn("Échec de purge pour la réservation {} : {}",
                    purge.reservationId(), ex.getClass().getSimpleName());
            }
        }
    }
}
