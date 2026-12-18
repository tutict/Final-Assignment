package com.tutict.finalassignmentbackend.service.auth;

public class AuthDependencyUnavailableException extends RuntimeException {
    public AuthDependencyUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
