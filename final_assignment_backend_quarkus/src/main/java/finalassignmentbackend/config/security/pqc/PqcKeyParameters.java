package finalassignmentbackend.config.security.pqc;

import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;

import java.security.PrivateKey;
import java.security.PublicKey;

/** Checks encoded parameter sets across Quarkus application and provider class loaders. */
public final class PqcKeyParameters {
    private PqcKeyParameters() {
    }

    public static boolean publicKeyUses(PublicKey key, ASN1ObjectIdentifier algorithm) {
        byte[] encoded = key == null ? null : key.getEncoded();
        return encoded != null && algorithm.equals(SubjectPublicKeyInfo.getInstance(encoded)
                .getAlgorithm().getAlgorithm());
    }

    public static boolean privateKeyUses(PrivateKey key, ASN1ObjectIdentifier algorithm) {
        byte[] encoded = key == null ? null : key.getEncoded();
        return encoded != null && algorithm.equals(PrivateKeyInfo.getInstance(encoded)
                .getPrivateKeyAlgorithm().getAlgorithm());
    }
}
