package com.qcs.oncall.app.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

final class MockAdminIdentity {
    private final byte[] credential;
    private final MockAdminAccess.Actor actor;

    MockAdminIdentity(String token, String id, String environment) {
        if (!token.matches("[A-Za-z0-9._~-]{32,256}") || !id.matches("[A-Za-z0-9@._:-]{1,128}")
                || !environment.matches("\\*|[a-z][a-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("Invalid local administrator configuration");
        }
        credential = token.getBytes(StandardCharsets.UTF_8);
        actor = new MockAdminAccess.Actor(id, environment);
    }

    boolean matches(String token) {
        return token != null && token.length() <= 256
                && MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8));
    }

    MockAdminAccess.Actor actor() {
        return actor;
    }
}
