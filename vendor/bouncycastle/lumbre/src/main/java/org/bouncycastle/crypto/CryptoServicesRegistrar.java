package org.bouncycastle.crypto;

import java.security.SecureRandom;

/**
 * Not theirs but ours, in the place of theirs. Theirs keeps the settings for all that Bouncy Castle can do, and names elliptic curves and DSA for that: 98 files more.
 * Of all that ML-KEM and SHA-3 ask for two things. May I do this? Without settings theirs says yes, always. And which randomness, if nobody gives any?
 */
public final class CryptoServicesRegistrar {
    private CryptoServicesRegistrar() { }

    public static void checkConstraints(CryptoServiceProperties what) { }

    public static SecureRandom getSecureRandom(SecureRandom given) {
        if (given == null) throw new IllegalArgumentException("Lumbre always brings its own"); // see Kem
        return given;
    }
}
