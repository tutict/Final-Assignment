package com.tutict.finalassignmentbackend.unified;
import com.tutict.finalassignmentbackend.service.auth.AuthWsService;
import com.tutict.finalassignmentbackend.security.PasswordRules;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
class PasswordContractTest {
    @Test void newPasswordPolicyPreservesWhitespaceAndBoundsEncodedBytes() {
        assertThat(PasswordRules.validNew(" spacepass ")).isTrue();
        assertThat(PasswordRules.validNew("x")).isFalse();
        assertThat(PasswordRules.validNew(" ".repeat(8))).isFalse();
        assertThat(PasswordRules.validNew("密".repeat(24))).isTrue();
        assertThat(PasswordRules.validNew("密".repeat(25))).isFalse();
    }
    @Test void dtoValidatesRegistrationAndKeepsHistoricalLogin() {
        try(var factory=Validation.buildDefaultValidatorFactory()) {
            var validator=factory.getValidator();
            var registration=new AuthWsService.RegisterRequest(); registration.setUsername("audit"); registration.setPassword("x");
            assertThat(validator.validate(registration)).isNotEmpty();
            var login=new AuthWsService.LoginRequest();login.setUsername("audit");login.setPassword("x");
            assertThat(validator.validate(login)).isEmpty();
        }
    }
}
