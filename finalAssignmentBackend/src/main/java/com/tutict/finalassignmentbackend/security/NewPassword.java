package com.tutict.finalassignmentbackend.security;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.*;
@Target({ElementType.FIELD,ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy=NewPasswordValidator.class)
public @interface NewPassword {
    String message() default "新密码须为8–100字符，UTF-8编码不超过72字节";
    boolean optional() default false;
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
