package com.acttub.actingapi.community.community.app;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import com.acttub.actingapi.community.community.app.CommunityRepository.EarlierWrite;
import com.acttub.actingapi.community.community.app.CommunityRepository.WriteRequest;
import com.acttub.actingapi.community.community.domain.CommunityComment;
import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.CanonicalJson;
import org.springframework.stereotype.Component;

/**
 * 글·댓글 쓰기의 재전송(docs/specs/common.md 「요청 재전송」). 일반 글, 모집 글, 피드백 요청 글, 댓글이 함께 쓴다.
 *
 * <p>같은 사람의 같은 요청 id 가 다시 오면 <b>다른 판정보다 먼저</b> 처음 쓴 것을 돌려준다. 겹쳐 온 두 요청은 표의 유일 색인이
 * 가른다 — 늦은 쪽의 쓰기가 통째로 되돌아가고 앞선 쪽이 쓴 것을 받는다. 요청 id 가 없으면(옛 앱) 늘 새로 쓴다.
 */
@Component
class CommunityWrites {
    private final CommunityRepository community;
    private final CanonicalJson canonical;

    CommunityWrites(CommunityRepository community, CanonicalJson canonical) {
        this.community = community;
        this.canonical = canonical;
    }

    /**
     * @param body 본문으로 볼 값들. 글의 종류를 앞에 두어 다른 종류의 쓰기가 같은 id 를 쓰면 본문이 다른 것이 된다
     * @param create 새로 쓰기. 받은 요청(없으면 {@code null})을 행에 함께 남긴다
     * @throws ApiException 422 request_fingerprint_mismatch(본문이 다름), 404 post_not_found(처음 글이 지워짐)
     */
    Written<CommunityPost> post(
            UUID authorId, UUID requestId, List<?> body, Function<WriteRequest, CommunityPost> create) {
        return once(requestId, body, id -> community.earlierPost(authorId, id), id -> {
            try {
                return community.getPost(id, authorId);
            } catch (CommunityContentNotFound exception) {
                throw new ApiException(404, "post_not_found", exception);
            }
        }, create);
    }

    /** {@link #post} 와 같고, 처음 댓글이 지워졌거나 그 글이 보이지 않으면 404 comment_not_found 다. */
    Written<CommunityComment> comment(
            UUID authorId, UUID requestId, List<?> body, Function<WriteRequest, CommunityComment> create) {
        return once(requestId, body, id -> community.earlierComment(authorId, id), id -> {
            try {
                return community.getComment(id, authorId);
            } catch (CommunityContentNotFound exception) {
                throw new ApiException(404, "comment_not_found", exception);
            }
        }, create);
    }

    private <T> Written<T> once(
            UUID requestId, List<?> body, Function<UUID, Optional<EarlierWrite>> find, Function<UUID, T> load,
            Function<WriteRequest, T> create) {
        if (requestId == null) {
            return new Written<>(create.apply(null), true);
        }
        WriteRequest request = new WriteRequest(requestId, canonical.fingerprint(body));
        Optional<EarlierWrite> earlier = find.apply(requestId);
        if (earlier.isEmpty()) {
            try {
                return new Written<>(create.apply(request), true);
            } catch (DuplicateRequest exception) {
                earlier = find.apply(requestId);
                if (earlier.isEmpty()) {
                    throw exception;
                }
            }
        }
        if (!request.fingerprint().equals(earlier.get().fingerprint())) {
            throw new ApiException(422, "request_fingerprint_mismatch");
        }
        return new Written<>(load.apply(earlier.get().id()), false);
    }
}
