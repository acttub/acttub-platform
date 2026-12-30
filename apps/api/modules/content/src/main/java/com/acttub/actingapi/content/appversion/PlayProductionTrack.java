package com.acttub.actingapi.content.appversion;

import com.acttub.actingapi.platform.json.LenientJson;
import com.google.auth.oauth2.ServiceAccountCredentials;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.stream.StreamSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Play 운영 트랙에서 <b>단계적 출시를 마친</b> 안드로이드 판(SOMA-1150). Google Play 개발자 API 를 읽기만 한다 — 편집을 열어
 * 트랙을 읽고 저장하지 않고 지운다(무료).
 *
 * <p>단계적 출시 중({@code inProgress})·중단({@code halted})인 출시는 그 판을 못 받는 사람이 있어 세지 않는다. 출시 이름에서 판을
 * 꺼낸다 — 이름을 비우고 올리면 Play 가 앱의 판 이름(1.2.0)으로 채우고, Play Console 기본값은 {@code 28 (1.2.0)} 이다. 이름에
 * 판이 없으면 그 출시를 모르는 것으로 본다.
 *
 * <p>키({@code PLAY_SERVICE_ACCOUNT_JSON}, 서비스 계정 JSON 또는 그 base64)가 없거나 못 읽으면 안드로이드는 늘 「모름」이라
 * 최소 판을 바꾸지 않는다. 키 내용은 로그에 싣지 않는다.
 */
@Component
@ConditionalOnProperty(name = "MIN_VERSION_AUTO_RAISE", havingValue = "true")
class PlayProductionTrack {

    static final String API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/";
    static final String SCOPE = "https://www.googleapis.com/auth/androidpublisher";
    private static final Logger LOG = LoggerFactory.getLogger(PlayProductionTrack.class);
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final boolean keyGiven;
    private final ServiceAccountCredentials account;
    private final String packageName;
    private final String api;
    private final RestClient http;

    @Autowired
    PlayProductionTrack(
            @Value("${PLAY_SERVICE_ACCOUNT_JSON:}") String key,
            @Value("${STORE_ANDROID_PACKAGE:com.acttub.app}") String packageName) {
        this(key, packageName, API, AppStoreLookup.builder());
    }

    PlayProductionTrack(String key, String packageName, String api, RestClient.Builder http) {
        this.keyGiven = key != null && !key.isBlank();
        this.account = keyGiven ? readAccount(key.strip()) : null;
        this.packageName = packageName.strip();
        this.api = api;
        this.http = http.build();
        if (account == null) {
            LOG.warn("play service account missing or unreadable — android minimum version stays as is");
        }
    }

    /** 키를 주었는가. 주었는데 못 읽는 것은 고장이지 설정하지 않은 것이 아니다. */
    boolean keyGiven() {
        return keyGiven;
    }

    synchronized Optional<AppVersion> live() {
        if (account == null) {
            return Optional.empty();
        }
        try {
            account.refreshIfExpired();
            String token = account.getAccessToken().getTokenValue();
            if (token.isBlank()) {
                throw new IllegalStateException("empty Play access token");
            }
            String bearer = "Bearer " + token;
            JsonNode edit = JSON.readTree(http.post().uri(api + "{pkg}/edits", packageName)
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{}")
                    .retrieve().body(String.class));
            String editId = LenientJson.asText(edit.path("id"), "");
            if (editId.isEmpty()) {
                LOG.warn("play edit has no id package={}", packageName);
                return Optional.empty();
            }
            try {
                JsonNode track = JSON.readTree(http.get()
                        .uri(api + "{pkg}/edits/{edit}/tracks/production", packageName, editId)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .retrieve().body(String.class));
                Optional<AppVersion> version = completed(track);
                if (version.isEmpty()) {
                    LOG.warn("play production track has no completed release with a version name package={}", packageName);
                }
                return version;
            } finally {
                discard(editId, bearer);
            }
        } catch (IOException | RuntimeException failure) {
            // 인증 예외에는 계정 이메일과 요청 주소, 응답 본문이 담길 수 있다.
            LOG.warn("play track read failed package={} reason={}", packageName, failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** 다 나간({@code completed}) 출시 중 가장 높은 판. */
    static Optional<AppVersion> completed(JsonNode track) {
        JsonNode releases = track.path("releases");
        if (!releases.isArray()) {
            return Optional.empty();
        }
        return StreamSupport.stream(releases.spliterator(), false)
                .filter(release -> "completed".equals(LenientJson.asText(release.path("status"), "")))
                .map(release -> AppVersion.find(LenientJson.asText(release.path("name"), "")))
                .flatMap(Optional::stream)
                .max(AppVersion::compareTo);
    }

    private void discard(String editId, String bearer) {
        try {
            http.delete().uri(api + "{pkg}/edits/{edit}", packageName, editId)
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .retrieve().toBodilessEntity();
        } catch (RuntimeException failure) {
            LOG.warn("play edit discard failed package={} reason={}", packageName, failure.getClass().getSimpleName());
        }
    }

    boolean configured() {
        return account != null;
    }

    /** fromStream이 요구하는 client_id와 private_key_id가 없는 기존 키도 받는다. */
    private static ServiceAccountCredentials readAccount(String key) {
        try {
            String text = key.startsWith("{") ? key : new String(Base64.getMimeDecoder().decode(key), StandardCharsets.UTF_8);
            JsonNode json = JSON.readTree(text);
            String email = LenientJson.asText(json.path("client_email"), "");
            String pem = LenientJson.asText(json.path("private_key"), "");
            if (email.isBlank() || pem.isBlank()) {
                return null;
            }
            String tokenUri = LenientJson.asText(json.path("token_uri"), "");
            return ServiceAccountCredentials.newBuilder()
                    .setClientEmail(email)
                    .setPrivateKeyString(pem)
                    .setPrivateKeyId(LenientJson.asText(json.path("private_key_id"), null))
                    .setTokenServerUri(tokenUri.isBlank() ? null : URI.create(tokenUri))
                    .setScopes(List.of(SCOPE))
                    .build()
                    .createWithCustomRetryStrategy(false);
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }
}
