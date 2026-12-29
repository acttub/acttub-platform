package com.acttub.actingapi.integration.media;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Decodes the full original audio without downmixing or a quiet-voice threshold. Not speech recognition. */
public final class AudioSignalEvidence {
    private static final String PEAK = "lavfi.astats.Overall.Peak_level=";
    private static final String SAMPLES = "lavfi.astats.Overall.Number_of_samples=";

    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger(AudioSignalEvidence.class.getName());
    private static final int ATTEMPTS = 2;
    private static final Duration TIMEOUT = Duration.ofSeconds(90);

    /**
     * 파일은 읽었지만 ffmpeg 가 소리를 하나도 풀지 못함(오류 종료·소리 프레임 0개). 들을 소리가 없으니 무음과 같은 길로 보낸다. 군데군데
     * 깨진 소리는 풀린 곳으로 판단한다 — 사람에게도 들리는 영상이다.
     */
    static final class Undecodable extends IOException {
        Undecodable(String message) { super(message); }
    }

    /**
     * 일시적인 ffmpeg 실패(자원 부족·시간 초과)로 배우 흐름이 막히지 않게 한 번 더 검사한다. 끝까지 소리를 풀지 못하면
     * ({@link Undecodable}) 들을 수 있는 소리가 없다고 본다(false). 시간 초과·파일 없음·측정 이상은 예외를 낸다.
     */
    public boolean hasSignal(Path source) {
        if (!Files.isReadable(source)) throw new IllegalStateException("audio signal inspection failed",
                new IOException("audio source is not readable"));
        for (int attempt = 1; ; attempt++) {
            try {
                return inspectOnce(source);
            } catch (IllegalStateException failure) {
                if (Thread.currentThread().isInterrupted() || failure.getCause() instanceof FfmpegLock.Busy) throw failure;
                if (attempt >= ATTEMPTS) {
                    if (!(failure.getCause() instanceof Undecodable)) throw failure;
                    LOGGER.log(java.util.logging.Level.WARNING,
                            "audio could not be decoded, treating as no audible sound: " + failure.getCause().getMessage());
                    return false;
                }
                LOGGER.log(java.util.logging.Level.WARNING,
                        "audio signal inspection failed, retrying: " + failure.getCause(), failure);
            }
        }
    }

    private boolean inspectOnce(Path source) {
        Path metadata = null;
        try {
            metadata = Files.createTempFile("coach-audio-evidence-", ".txt");
            Path output = metadata;
            FfmpegLock.run(FfmpegLock.REQUEST_WAIT, () -> {
                measure(Ffmpeg.command(
                        // 많이 깨졌을 때 스스로 오류로 끝나는 기준이 ffmpeg 버전마다 달라 끈다. 풀린 프레임 수로만 가른다.
                        List.of("ffmpeg", "-hide_banner", "-nostdin", "-max_error_rate", "1", "-loglevel", "error"),
                        Ffmpeg.audio(source),
                        List.of("-map", "0:a:0", "-vn", "-af", "astats=metadata=1:reset=0:measure_perchannel=Number_of_NaNs+Number_of_Infs:"
                                + "measure_overall=Peak_level+Number_of_samples,ametadata=mode=print:file=-",
                        "-f", "null", "-")), output);
                return null;
            });
            try (BufferedReader lines = Files.newBufferedReader(metadata)) {
                return hasSignal(lines);
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("audio signal inspection failed", failure);
        } finally {
            if (metadata != null) {
                try { Files.deleteIfExists(metadata); }
                catch (IOException cleanup) { metadata.toFile().deleteOnExit(); }
            }
        }
    }

    /** Every frame must have cumulative sample and peak measurements, including the final frame. */
    static boolean hasSignal(BufferedReader lines) throws IOException {
        int frames = 0;
        int peaks = 0;
        int counts = 0;
        double samples = 0;
        double maximum = Double.NEGATIVE_INFINITY;
        boolean framePeak = false;
        boolean frameSamples = false;
        String line;
        while ((line = lines.readLine()) != null) {
            if (line.startsWith("frame:")) {
                if (frames > 0 && (!framePeak || !frameSamples)) throw new IOException("incomplete audio measurements");
                frames++;
                framePeak = false;
                frameSamples = false;
            } else if (line.startsWith(PEAK)) {
                if (frames == 0 || framePeak) throw new IOException("invalid audio measurements");
                String value = line.substring(PEAK.length()).strip();
                double peak = "-inf".equals(value) ? Double.NEGATIVE_INFINITY : Double.parseDouble(value);
                if (Double.isNaN(peak) || peak == Double.POSITIVE_INFINITY) throw new IOException("invalid audio peak");
                maximum = Math.max(maximum, peak);
                peaks++;
                framePeak = true;
            } else if (line.startsWith(SAMPLES)) {
                if (frames == 0 || frameSamples) throw new IOException("invalid audio measurements");
                double count = Double.parseDouble(line.substring(SAMPLES.length()).strip());
                if (!Double.isFinite(count) || count <= samples || count != Math.rint(count)) {
                    throw new IOException("invalid audio sample count");
                }
                samples = count;
                counts++;
                frameSamples = true;
            } else if (line.startsWith("lavfi.astats.")
                    && (line.contains(".Number of NaNs=") || line.contains(".Number of Infs="))) {
                double invalid = Double.parseDouble(line.substring(line.indexOf('=') + 1).strip());
                if (invalid != 0) throw new IOException("non-finite audio samples");
            }
        }
        if (frames == 0) throw new Undecodable("no decoded audio frames");
        if (frames != peaks || frames != counts || !framePeak || !frameSamples) {
            throw new IOException("incomplete audio measurements");
        }
        // Only exact zero throughout the entire recording is silence. Never reject whispers by loudness.
        return maximum != Double.NEGATIVE_INFINITY;
    }

    /** 깨진 묶음마다 나오는 오류 글은 받지 않는다. 파일이 크면 그 글도 끝없이 커진다. */
    private static void measure(List<String> command, Path output) throws Exception {
        try {
            Ffmpeg.process("audio signal", ProcessBuilder.Redirect.to(output.toFile())).run(command, TIMEOUT);
        } catch (Ffmpeg.ExitFailure failure) {
            throw new Undecodable(failure.getMessage());
        }
    }
}
