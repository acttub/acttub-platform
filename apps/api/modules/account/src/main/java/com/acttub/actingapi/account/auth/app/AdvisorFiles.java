package com.acttub.actingapi.account.auth.app;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.platform.web.Hashing;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 자문위원 목록과 사람마다 쓴 코칭 글({@code resources/coaching/advisors}).
 *
 * <p>폴더에는 "이메일 SHA-256 id" 줄을 모은 {@code advisors.txt} 와, id 마다 {@code <id>.txt}(한국어 대화),
 * {@code <id>.en.txt}(그 밖의 말, 있을 때만)가 있다. 저장소가 공개라 이메일과 이름은 적지 않고, id 는 {@code advisor-1} 처럼 번호로
 * 짓는다. id 는 대화 기록에 남으므로 한 번 쓴 것을 다른 사람에게 다시 주지 않는다. 목록에 있는 글이 빠지면 서버가 뜨지 않는다.
 */
@Service
public final class AdvisorFiles {

    private static final Pattern LINE = Pattern.compile("([0-9a-f]{64}) ([a-z0-9][a-z0-9-]*)");

    private final Map<String, String> idByHash;
    private final Map<String, String> texts;

    /** @param folder 시험은 시험용 목록이 든 폴더를 준다 */
    public AdvisorFiles(@Value("${acttub.advisors.folder:/coaching/advisors}") String folder) {
        this.idByHash = list(AppResources.text(folder + "/advisors.txt"));
        this.texts = new HashMap<>();
        for (String id : Set.copyOf(idByHash.values())) {
            texts.put(key(id, true), AppResources.text(folder + "/" + id + ".txt").strip());
            String english = folder + "/" + id + ".en.txt";
            if (AppResources.exists(english)) texts.put(key(id, false), AppResources.text(english).strip());
        }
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

    private static String key(String id, boolean korean) {
        return korean ? id : id + ".en";
    }

    private static String hash(String email) {
        return Hashing.sha256Hex(email.strip().toLowerCase(Locale.ROOT));
    }
}
