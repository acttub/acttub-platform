package com.acttub.actingapi.community.community.app;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.community.community.domain.CommunityPost;
import com.acttub.actingapi.community.community.domain.ContactInfo;
import com.acttub.actingapi.community.community.domain.PartnerRecruitment;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.stereotype.Service;

/**
 * 연습 파트너 모집 글의 규칙(SOMA-1309). 모집 글은 글 하나에 모집 정보 하나가 붙은 것이고, 연락은 글쓴이 이름의 1:1 메시지로
 * 한다 — 공개 연락처는 일반 글과 같이 제목·본문·모집 칸 어디에도 쓸 수 없다.
 */
@Service
public class PartnerRecruitmentService {

    private final PartnerRecruitmentRepository recruitments;
    private final CommunityWrites writes;

    public PartnerRecruitmentService(PartnerRecruitmentRepository recruitments, CommunityWrites writes) {
        this.writes = writes;
        this.recruitments = recruitments;
    }

    /**
     * 모집 글을 쓴다. 모집 칸이 비었거나 연락처가 있으면 422 {@code community_contact_info}·400 {@code invalid_recruitment}, 읽을 수 없는 글자가 있으면
     * 400 {@code unreadable_text}, 탈퇴가 먼저
     * 끝났으면 403 {@code account_deactivated}. 같은 {@code requestId} 의 재전송은 이 판정보다 먼저 처음 글을 돌려준다.
     *
     * @param requestId 앱이 만든 요청 id. 옛 앱은 보내지 않는다({@code null})
     */
    public Written<CommunityPost> create(
            UUID authorId, String title, String body, String roles, String timeSlots, String practiceMode,
            UUID requestId) {
        return writes.post(authorId, requestId,
                Arrays.asList("partner_recruitment", title, body, roles, timeSlots, practiceMode),
                request -> insert(authorId, title, body, roles, timeSlots, practiceMode, request));
    }

    private CommunityPost insert(
            UUID authorId, String title, String body, String roles, String timeSlots, String practiceMode,
            CommunityRepository.WriteRequest request) {
        if (roles == null || roles.isBlank() || roles.length() > PartnerRecruitment.FIELD_MAX
                || timeSlots == null || timeSlots.isBlank() || timeSlots.length() > PartnerRecruitment.FIELD_MAX
                || !PartnerRecruitment.PRACTICE_MODES.contains(practiceMode)) {
            throw new ApiException(400, "invalid_recruitment");
        }
        if (ContactInfo.contains(title) || ContactInfo.contains(body)
                || ContactInfo.contains(roles) || ContactInfo.contains(timeSlots)) {
            throw new ApiException(422, "community_contact_info");
        }
        InputCharset.require(title, body, roles, timeSlots);
        try {
            return recruitments.create(authorId, title, body, roles, timeSlots, practiceMode, request);
        } catch (AuthorNotActive exception) {
            throw new ApiException(403, "account_deactivated", exception);
        } catch (CommunityContentNotFound exception) {
            throw new ApiException(404, "category_not_found", exception);
        }
    }

    /** 글들의 모집 정보. 모집 글이 아닌 글은 맵에 없다. */
    public Map<UUID, PartnerRecruitment> find(Collection<UUID> postIds) {
        return postIds.isEmpty() ? Map.of() : recruitments.find(List.copyOf(postIds));
    }

    /** 글쓴이만 마감한다. 남이면 403 {@code not_author}, 모집 글이 아니거나 없으면 404 {@code post_not_found}. */
    public PartnerRecruitment close(UUID postId, UUID userId) {
        try {
            return recruitments.close(postId, userId);
        } catch (CommunityContentNotFound exception) {
            throw new ApiException(404, "post_not_found", exception);
        } catch (NotAuthor exception) {
            throw new ApiException(403, "not_author", exception);
        }
    }
}
