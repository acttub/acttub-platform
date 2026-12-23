package com.acttub.actingapi.platform.security;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

final class RecordingGate extends AccessGate {
    private final List<String> called;

    RecordingGate(List<String> called) {
        super(null, null, null, null);
        this.called = called;
    }

    @Override
    public AuthenticatedUser gatedUser(HttpServletRequest request) {
        called.add("gatedUser");
        return null;
    }

    @Override
    public AuthenticatedUser consentedUser(HttpServletRequest request) {
        called.add("consentedUser");
        return null;
    }

    @Override
    public AuthenticatedUser privacyConsentedUser(HttpServletRequest request) {
        called.add("privacyConsentedUser");
        return null;
    }

    @Override
    public AuthenticatedUser guestUser(HttpServletRequest request) {
        called.add("guestUser");
        return null;
    }
}
