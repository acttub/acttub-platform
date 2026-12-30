package com.acttub.actingapi.integration.storage;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import software.amazon.awssdk.auth.credentials.AwsCredentials;

/**
 * 내려받는 임시 주소를 직접 서명한다(AWS Signature V4, 쿼리 방식). AWS 도구의 presigner 는 주소 하나마다 요청을 통째로 꾸며
 * 0.4ms 를 쓴다. 목록 한 번에 사진 주소가 수십 개라 그 시간이 요청의 대부분이었다. 서명에 드는 것은 글 하나와 해시 두 번이다.
 * 결과가 AWS 도구의 것과 같은지는 PlaybackUrlSignerTest 가 견준다.
 */
final class PlaybackUrlSigner {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final HexFormat HEX = HexFormat.of();
    private static final String SAFE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.~";

    private record DayKey(String day, String secret, byte[] key) {}

    private final String base;
    private final String prefix;
    private final String host;
    private final String region;
    private volatile DayKey dayKey;

    PlaybackUrlSigner(URI endpoint, String bucket, String region, boolean pathStyle) {
        this.region = region;
        String authority = endpoint.getAuthority();
        this.host = pathStyle ? authority : bucket + "." + authority;
        this.base = endpoint.getScheme() + "://" + host;
        this.prefix = pathStyle ? "/" + encode(bucket, false) + "/" : "/";
    }

    String sign(AwsCredentials credentials, String objectKey, int expiresInSeconds, Instant now) {
        String stamp = STAMP.format(now);
        String day = stamp.substring(0, 8);
        String scope = day + "/" + region + "/s3/aws4_request";
        String path = prefix + encode(objectKey, true);
        String credential = encode(credentials.accessKeyId() + "/" + scope, false);
        // 서명할 때는 칸을 이름 순서로 놓고, 주소에는 AWS 도구와 같은 순서로 적는다.
        String request = "GET\n" + path + "\nX-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=" + credential + "&X-Amz-Date=" + stamp
                + "&X-Amz-Expires=" + expiresInSeconds + "&X-Amz-SignedHeaders=host\nhost:" + host + "\n\nhost\nUNSIGNED-PAYLOAD";
        String toSign = "AWS4-HMAC-SHA256\n" + stamp + "\n" + scope + "\n" + HEX.formatHex(sha256(request));
        return base + path + "?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Date=" + stamp + "&X-Amz-SignedHeaders=host&X-Amz-Credential=" + credential
                + "&X-Amz-Expires=" + expiresInSeconds + "&X-Amz-Signature=" + HEX.formatHex(hmac(dayKey(credentials.secretAccessKey(), day), toSign));
    }

    /** 서명 열쇠는 하루에 하나다. */
    private byte[] dayKey(String secret, String day) {
        DayKey known = dayKey;
        if (known == null || !known.day.equals(day) || !known.secret.equals(secret)) {
            byte[] key = hmac(hmac(hmac(hmac(("AWS4" + secret).getBytes(StandardCharsets.UTF_8), day), region), "s3"), "aws4_request");
            known = new DayKey(day, secret, key);
            dayKey = known;
        }
        return known.key;
    }

    private static String encode(String text, boolean keepSlash) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if (SAFE.indexOf(c) >= 0 || keepSlash && c == '/') out.append(c);
            else out.append('%').append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16)))
                    .append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)));
        }
        return out.toString();
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
