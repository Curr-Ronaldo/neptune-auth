package com.neptune.auth.common;

/** Committed login-frequency lockout result (ClientAuthService excludes it from rollback). */
public class LoginFrequencyLockedException extends ApiCodeException {
    public LoginFrequencyLockedException(String message) { super("login_frequency_locked", message, 403); }
}
