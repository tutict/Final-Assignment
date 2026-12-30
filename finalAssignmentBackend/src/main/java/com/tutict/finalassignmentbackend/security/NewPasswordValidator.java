package com.tutict.finalassignmentbackend.security;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
public class NewPasswordValidator implements ConstraintValidator<NewPassword,String> {
    private boolean optional;
    public void initialize(NewPassword annotation) { optional=annotation.optional(); }
    public boolean isValid(String value,ConstraintValidatorContext context) {
        return optional&&(value==null||value.isEmpty())||PasswordRules.validNew(value);
    }
}
