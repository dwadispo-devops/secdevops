package ma.ensa.pharma.prescription.storage;

import ma.ensa.pharma.prescription.file.ImagePreprocessor.PreparedImage;
import ma.ensa.pharma.prescription.storage.ImageEncryptionService.EncryptedData;
import ma.ensa.pharma.prescription.storage.PrescriptionStorageService.StoredImage;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecordsAvecTableauxTest {

    private static byte[] octets(int... valeurs) {
        byte[] resultat = new byte[valeurs.length];
        for (int i = 0; i < valeurs.length; i++) {
            resultat[i] = (byte) valeurs[i];
        }
        return resultat;
    }

    @Test
    void encryptedDataCompareLeContenuDesTableaux() {
        EncryptedData a = new EncryptedData(octets(1, 2), octets(3, 4, 5));
        EncryptedData b = new EncryptedData(octets(1, 2), octets(3, 4, 5));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new EncryptedData(octets(9, 2), octets(3, 4, 5)));
        assertThat(a).isNotEqualTo(new EncryptedData(octets(1, 2), octets(9)));
        Object autreType = "autre";
        Object aucun = null;
        assertThat(a.equals(autreType)).isFalse();
        assertThat(a.equals(aucun)).isFalse();
    }

    @Test
    void encryptedDataNAfficheQueLaTailleDesDonnees() {
        assertThat(new EncryptedData(octets(1, 2), octets(3, 4, 5)))
                .hasToString("EncryptedData[iv=2 octets, cipherText=3 octets]");
        assertThat(new EncryptedData(null, null))
                .hasToString("EncryptedData[iv=null, cipherText=null]");
    }

    @Test
    void storedImageCompareLeTypeEtLeContenu() {
        StoredImage a = new StoredImage("image/png", octets(1, 2, 3));
        StoredImage b = new StoredImage("image/png", octets(1, 2, 3));

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new StoredImage("image/jpeg", octets(1, 2, 3)));
        assertThat(a).isNotEqualTo(new StoredImage("image/png", octets(1, 2)));
        Object autreType = "autre";
        Object aucun = null;
        assertThat(a.equals(autreType)).isFalse();
        assertThat(a.equals(aucun)).isFalse();
    }

    @Test
    void storedImageNAfficheJamaisLeContenuDeLImage() {
        assertThat(new StoredImage("image/png", octets(1, 2, 3)))
                .hasToString("StoredImage[mediaType=image/png, data=3 octets]");
        assertThat(new StoredImage(null, null))
                .hasToString("StoredImage[mediaType=null, data=null]");
    }

    @Test
    void preparedImageCompareTousLesChamps() {
        PreparedImage a = new PreparedImage(octets(1, 2), 100, 200, false);
        PreparedImage b = new PreparedImage(octets(1, 2), 100, 200, false);

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
        assertThat(a).isNotEqualTo(new PreparedImage(octets(1, 2), 101, 200, false));
        assertThat(a).isNotEqualTo(new PreparedImage(octets(1, 2), 100, 201, false));
        assertThat(a).isNotEqualTo(new PreparedImage(octets(1, 2), 100, 200, true));
        assertThat(a).isNotEqualTo(new PreparedImage(octets(9), 100, 200, false));
        Object autreType = "autre";
        Object aucun = null;
        assertThat(a.equals(autreType)).isFalse();
        assertThat(a.equals(aucun)).isFalse();
    }

    @Test
    void preparedImageNAfficheQueLaTailleDuPng() {
        assertThat(new PreparedImage(octets(1, 2, 3, 4), 100, 200, true))
                .hasToString("PreparedImage[png=4 octets, width=100, height=200, multiPage=true]");
        assertThat(new PreparedImage(null, 1, 2, false))
                .hasToString("PreparedImage[png=null, width=1, height=2, multiPage=false]");
    }
}
