package com.tutict.finalassignmentbackend.dto.request;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
@Data
public class LoginCredentials {
    @NotBlank(message="username must not be blank") private String username;
    @NotBlank(message="password must not be blank") private String password;
}
