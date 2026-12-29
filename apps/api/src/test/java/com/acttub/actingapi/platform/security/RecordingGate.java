package com.acttub.actingapi.platform.security;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

final class RecordingGate extends AccessGate {
    private final List<String> called;

    RecordingGate(List<String> called) {
        super(null, null, null, null, null);
        this.called = called;
    }

    /** 운영 토큰을 보는 자리도 같은 목록에 적는다. */
    static OperatorGate operators(List<String> called) {
        return new OperatorGate(null, null, "") {
            @Override
            void require(HttpServletRequest request, HttpServletResponse response) {
                called.add("operator");
            }
        };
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
    public AuthenticatedUser guestUser(HttpServletRequest request) {
        called.add("guestUser");
        return null;
    }
}
