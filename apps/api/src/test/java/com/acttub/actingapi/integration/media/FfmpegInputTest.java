package com.acttub.actingapi.integration.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.acttub.actingapi.integration.process.ChildProcess;
import com.sun.net.httpserver.HttpServer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ffmpeg·ffprobe 로 올라온 파일을 여는 자리의 약속 — 정한 형식으로만 연다. */
class FfmpegInputTest {
    @TempDir
    Path directory;

    @Test
    void anUploadedFileCannotMakeTheServerCallAnotherAddress() throws Exception {
        assumeTrue(ChildProcess.find("ffmpeg") != null && ChildProcess.find("ffprobe") != null, "ffmpeg/ffprobe 가 없다");
        List<String> requested = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        String address = "http://127.0.0.1:" + server.getAddress().getPort();
        byte[] manifest = """
                <?xml version="1.0"?>
                <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT10S" minBufferTime="PT1S"
                 profiles="urn:mpeg:dash:profile:isoff-on-demand:2011"><Period><AdaptationSet mimeType="video/mp4">
                <Representation id="1" bandwidth="1000" codecs="avc1.42c01e" width="16" height="16"><BaseURL>%s/other</BaseURL>
                <SegmentBase indexRange="0-10"/></Representation></AdaptationSet></Period></MPD>
                """.formatted(address).getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            requested.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(200, manifest.length);
            exchange.getResponseBody().write(manifest);
            exchange.close();
        });
        server.start();
        try {
            Path file = Files.write(directory.resolve("take.mp4"), manifest);
            List<ThrowingCallable> readers = new ArrayList<>(List.of(
                    () -> new VideoProbe().durationMs(file.toString()),
                    () -> new VideoProbe().hasAudio(file),
                    () -> new PosterFrameExtractor().extract(file, 0),
                    () -> new VideoFrameEvidence().entirelyBlack(file),
                    () -> new AudioExtractor().extract(file, Duration.ofSeconds(5)),
                    () -> new AudioTranscoder().toM4a(file, Duration.ofSeconds(1)),
                    () -> new AudioJoiner().join(List.of(file), 0, Duration.ofSeconds(1)),
                    () -> new FramedVideoComposer().still(file.toString()),
                    () -> new FaceMosaicRenderer(() -> (bgr, width, height) -> List.of()).render(file)));
            assertThat(readers).allSatisfy(reader -> assertThat(catchThrowable(reader)).isNotNull());
            assertThat(new AudioSignalEvidence().hasSignal(file)).isFalse();
            assertThat(requested).isEmpty();

            // 저장소 주소로 읽을 때는 그 주소만 부른다.
            assertThat(catchThrowable(() -> new VideoProbe().durationMs(address + "/take.mp4"))).isInstanceOf(VideoProbe.Unusable.class);
            assertThat(catchThrowable(() -> new FramedVideoComposer().still(address + "/take.mp4"))).isInstanceOf(IOException.class);
            assertThat(requested).isNotEmpty().allMatch("/take.mp4"::equals);
        } finally {
            server.stop(0);
        }
    }
}
