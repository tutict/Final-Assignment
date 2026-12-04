package finalassignmentbackend.reliability;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LedgerFingerprintTest {
    @Test void writeOnlyCredentialsParticipateInTheInputFingerprint() {
        var user=new finalassignmentbackend.entity.SysUser();user.setUsername("fingerprint-user");user.setPassword("first password");
        LedgerFingerprint fingerprint=new LedgerFingerprint("stable-test-secret");
        String original=fingerprint.of(new LedgerScope("USER_CREATE","POST","users"),user);
        user.setPassword("different password");
        assertNotEquals(original,fingerprint.of(new LedgerScope("USER_CREATE","POST","users"),user));
    }
    @Test void nestedWriteOnlyCredentialsAreMaskedWithTheServerSecret() {
        var user=new finalassignmentbackend.entity.SysUser();user.setUsername("nested-user");user.setPassword("guessable password");
        var request=java.util.Map.of("user",user);
        var scope=new LedgerScope("USER_CREATE","POST","users");
        assertNotEquals(new LedgerFingerprint("server-one").of(scope,request),new LedgerFingerprint("server-two").of(scope,request));
    }
    private final LedgerScope scope=new LedgerScope("PAYMENT_UPDATE","PUT","payment/7");
    @Test void operationAndTargetBelongToRequestIdentity() {
        LedgerFingerprint fp=new LedgerFingerprint("test-fingerprint-secret");
        String first=assertDoesNotThrow(()->fp.of(scope,Map.of("amount",10)));
        assertNotEquals(first,fp.of(new LedgerScope("PAYMENT_UPDATE","PUT","payment/8"),Map.of("amount",10)));
        assertNotEquals(first,fp.of(new LedgerScope("FINE_UPDATE","PUT","payment/7"),Map.of("amount",10)));
    }
    @Test void serverTimesDoNotChangeIdentityButFreeNestedDataDoes() {
        LedgerFingerprint fp=new LedgerFingerprint("test-fingerprint-secret");
        String first=assertDoesNotThrow(()->fp.of(scope,Map.of("createdAt","first","nested",Map.of("createdAt","content"))));
        assertEquals(first,fp.of(scope,Map.of("createdAt","second","nested",Map.of("createdAt","content"))));
        assertNotEquals(first,fp.of(scope,Map.of("createdAt","first","nested",Map.of("createdAt","different"))));
    }
    @Test void credentialIdentityUsesServerSecretRatherThanAPublicPasswordDigest() {
        LedgerFingerprint first=new LedgerFingerprint("first-server-secret"),second=new LedgerFingerprint("second-server-secret");
        String hash=assertDoesNotThrow(()->first.of(scope,Map.of("username","user","password","guessable")));
        assertNotEquals(hash,second.of(scope,Map.of("username","user","password","guessable")));
        assertEquals(first.of(scope,Map.of("amount",10)),second.of(scope,Map.of("amount",10)));
    }
}
