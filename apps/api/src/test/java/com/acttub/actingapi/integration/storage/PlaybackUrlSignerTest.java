package com.acttub.actingapi.integration.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/** 직접 서명한 내려받기 주소가 AWS 도구가 만든 것과 같은지 견준다. 저장소 둘(AWS 는 버킷이 호스트에, R2 는 경로에)을 다 본다. */
class PlaybackUrlSignerTest {
    private static final AwsBasicCredentials KEY = AwsBasicCredentials.create("AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    @ParameterizedTest
    @CsvSource({
        "https://s3.ap-northeast-2.amazonaws.com, ap-northeast-2, false",
        "https://account.r2.cloudflarestorage.com, auto, true",
        "http://127.0.0.1:18590, auto, true"})
    void signsTheSameUrlAsTheAwsTool(String endpoint, String region, boolean pathStyle) throws Exception {
        PlaybackUrlSigner signer = new PlaybackUrlSigner(URI.create(endpoint), "videos", region, pathStyle);
        try (S3Presigner tool = S3Presigner.builder().region(Region.of(region)).endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(KEY))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(pathStyle).build()).build()) {
            for (String key : List.of("users/u1/uploads/take.mp4", "users/u1/한글 이름 (1)+a&b=c~d*e!'.mp4", "a//b/100%/😀.png")) {
                URI expected = tool.presignGetObject(GetObjectPresignRequest.builder().signatureDuration(Duration.ofSeconds(600))
                        .getObjectRequest(GetObjectRequest.builder().bucket("videos").key(key).build()).build()).url().toURI();
                Map<String, String> query = query(expected);

                URI signed = URI.create(signer.sign(KEY, key, 600,
                        LocalDateTime.parse(query.get("X-Amz-Date"), STAMP).toInstant(ZoneOffset.UTC)));

                assertThat(signed.getAuthority()).isEqualTo(expected.getAuthority());
                assertThat(signed.getRawPath()).isEqualTo(expected.getRawPath());
                assertThat(query(signed)).isEqualTo(query);
            }
        }
    }

    private static Map<String, String> query(URI url) {
        Map<String, String> found = new TreeMap<>();
        for (String pair : url.getRawQuery().split("&")) {
            found.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
        }
        return found;
    }
}
