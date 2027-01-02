package app.lumbre;

import java.util.Arrays;
import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.crypto.kems.MLKEMExtractor;
import org.bouncycastle.crypto.kems.MLKEMGenerator;
import org.bouncycastle.crypto.params.MLKEMParameters;
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters;
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters;

/** The ML-KEM-1024 of Bouncy Castle, with the same four operations as our Kem. Only to compare: nothing of this goes into the app. */
final class KemBouncy {
    private static final MLKEMParameters SIZE = MLKEMParameters.ml_kem_1024;

    private KemBouncy() { }

    static MLKEMPrivateKeyParameters own(byte[] key) { return new MLKEMPrivateKeyParameters(SIZE, key); }

    static byte[] publicKey(byte[] seed) { return own(seed).getPublicKey(); }

    static byte[][] wrap(byte[] pub, byte[] random32) {
        SecretWithEncapsulation s = MLKEMGenerator.internalGenerateEncapsulated(new MLKEMPublicKeyParameters(SIZE, pub), random32);
        return new byte[][]{s.getSecret(), s.getEncapsulation()};
    }

    static byte[] unwrap(byte[] seed, byte[] cipher) { return new MLKEMExtractor(own(seed)).extractSecret(cipher); }

    static boolean valid(byte[] pub) {
        try {
            return Arrays.equals(new MLKEMPublicKeyParameters(SIZE, pub).getEncoded(), pub);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
