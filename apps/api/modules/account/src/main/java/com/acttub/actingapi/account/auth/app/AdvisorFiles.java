package com.acttub.actingapi.account.auth.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.platform.web.Hashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 자문위원 목록과 사람마다 쓴 코칭 글. 저장소가 공개라 서버에 둔 폴더에서 읽는다(docs/deploy/DEPLOY-HOME.md §2).
 *
 * <p>폴더에는 "이메일 SHA-256 id" 줄을 모은 {@code advisors.txt} 와, id 마다 {@code <id>.txt}(한국어 대화),
 * {@code <id>.en.txt}(그 밖의 말, 있을 때만)가 있다. 켜질 때 한 번 읽으므로 고친 글은 api 를 다시 띄워야 쓰인다.
 *
 * <p>폴더나 파일을 읽지 못해도 서버는 뜬다. 그 자문위원은 일반 배우와 같은 코칭을 받고, 무엇이 빠졌는지 로그에 남는다.
 */
@Service
public final class AdvisorFiles {

    private static final Logger LOG = LoggerFactory.getLogger(AdvisorFiles.class);

    private static final Pattern LINE = Pattern.compile("([0-9a-f]{64}) ([a-z0-9][a-z0-9-]*)");

    private final Map<String, String> idByHash;
    private final Map<String, String> texts;

    @Autowired
    AdvisorFiles(@Value("${ACTTUB_ADVISORS_DIR:/etc/acttub/advisors}") String folder) {
        this(Path.of(folder));
    }

    public AdvisorFiles(Path folder) {
        this.idByHash = list(read(folder.resolve("advisors.txt")).orElse(""));
        this.texts = new HashMap<>();
        for (String id : Set.copyOf(idByHash.values())) {
            read(folder.resolve(id + ".txt")).ifPresentOrElse(text -> texts.put(key(id, true), text),
                    () -> LOG.warn("advisor file is missing id={}", id));
            read(folder.resolve(id + ".en.txt")).ifPresent(text -> texts.put(key(id, false), text));
        }
        LOG.info("advisor files accounts={} texts={}", idByHash.size(), texts.size());
    }

    /** 이 이메일의 자문위원 id. 자문위원이 아니면 비어 있다. */
    public Optional<String> id(String email) {
        return Optional.ofNullable(idByHash.get(hash(email)));
    }

    /** 자문위원 계정의 이메일 해시 전부. */
    public Set<String> emailHashes() {
        return idByHash.keySet();
    }

    /** 이 자문위원의 코칭 글. 그 말로 쓴 글이 없으면 비어 있다. */
    public Optional<String> text(String id, boolean korean) {
        return Optional.ofNullable(texts.get(key(id, korean)));
    }

    private static Map<String, String> list(String text) {
        Map<String, String> ids = new HashMap<>();
        text.lines().map(line -> LINE.matcher(line.strip())).filter(Matcher::matches)
                .forEach(line -> ids.putIfAbsent(line.group(1), line.group(2)));
        return Map.copyOf(ids);
    }

    private static Optional<String> read(Path file) {
        if (!Files.exists(file)) return Optional.empty();
        try {
            return Optional.of(Files.readString(file, StandardCharsets.UTF_8).strip());
        } catch (IOException unreadable) {
            LOG.warn("advisor file is unreadable file={}", file.getFileName(), unreadable);
            return Optional.empty();
        }
    }

    private static String key(String id, boolean korean) {
        return korean ? id : id + ".en";
    }

    private static String hash(String email) {
        return Hashing.sha256Hex(email.strip().toLowerCase(Locale.ROOT));
    }
}
