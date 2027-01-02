package lab

import java.security.SecureRandom
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto

/** Everything from Bouncy Castle, also the encryption. */
object Bouncy { fun crypto() = BcTlsCrypto(SecureRandom()) }
