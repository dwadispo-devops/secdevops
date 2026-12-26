package ma.medidispo.pharmacy_service.reservation;

import ma.medidispo.pharmacy_service.notification.NotificationService;
import ma.medidispo.pharmacy_service.review.PrescriptionClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

class ReservationImagePurgeRetryTest {

    @Test
    void purgeSuccess_marksTaskCompleted() {
        var repository = mock(ReservationRepository.class);
        var client = mock(PrescriptionClient.class);
        var notifications = mock(NotificationService.class);
        var codes = mock(PickupCodeGenerator.class);

        UUID reservation = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        UUID prescription = UUID.randomUUID();

        when(repository.claimDueImagePurges(50)).thenReturn(List.of(
                new ReservationRepository.PendingImagePurge(reservation, patient, prescription)));

        var service = new ReservationService(notifications, repository, codes, client);
        service.retryPendingImagePurges();

        verify(client).purgeImage(patient, prescription);
        verify(repository).markImagePurgeCompleted(reservation);
        verify(repository, never()).recordImagePurgeFailure(any(), anyString());
    }

    @Test
    void purgeFailure_recordsRetry() {
        var repository = mock(ReservationRepository.class);
        var client = mock(PrescriptionClient.class);
        var notifications = mock(NotificationService.class);
        var codes = mock(PickupCodeGenerator.class);

        UUID reservation = UUID.randomUUID();
        UUID patient = UUID.randomUUID();
        UUID prescription = UUID.randomUUID();

        when(repository.claimDueImagePurges(50)).thenReturn(List.of(
                new ReservationRepository.PendingImagePurge(reservation, patient, prescription)));

        doThrow(new IllegalStateException("network error"))
                .when(client).purgeImage(patient, prescription);

        var service = new ReservationService(notifications, repository, codes, client);
        service.retryPendingImagePurges();

        verify(repository).recordImagePurgeFailure(reservation, "IllegalStateException");
        verify(repository, never()).markImagePurgeCompleted(reservation);
    }
}
