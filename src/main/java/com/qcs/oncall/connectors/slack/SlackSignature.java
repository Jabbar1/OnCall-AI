package com.qcs.oncall.connectors.slack;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class SlackSignature {
    private static final int MAX_SKEW_SECONDS = 300;
    private final SecretKeySpec key;

    public SlackSignature(String secret) {
        if (secret == null || !secret.matches("[A-Za-z0-9_-]{32,128}")) {
            throw new IllegalArgumentException("Invalid Slack fixture signing secret");
        }
        key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public boolean verifies(String timestamp, String signature, byte[] body, Instant now) {
        if (timestamp == null || !timestamp.matches("[0-9]{1,12}")
                || signature == null || !signature.matches("v0=[a-f0-9]{64}")) return false;
        long seconds = Long.parseLong(timestamp);
        long current = now.getEpochSecond();
        if (seconds < current - MAX_SKEW_SECONDS || seconds > current + MAX_SKEW_SECONDS) return false;
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(("v0:" + timestamp + ":").getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature, 3, signature.length()));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Slack signature verification unavailable", unavailable);
        }
    }
}
