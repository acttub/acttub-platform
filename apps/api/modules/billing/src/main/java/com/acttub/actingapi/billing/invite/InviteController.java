package com.acttub.actingapi.billing.invite;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import com.acttub.actingapi.billing.invite.InviteDtos.InviteMe;
import com.acttub.actingapi.billing.invite.InviteDtos.InviteRedeemRequest;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 친구 초대(SOMA-865, account.invite). 스위치 {@code INVITE_ENABLED} 가 꺼져 있으면 모든 경로가 404 {@code invite_unavailable} 이고
 * 앱은 그것으로 초대 입구를 숨긴다. 계약은 specs/account/invite.md 가 정한다.
 *
 * <ul>
 *   <li>{@code GET /v2/invite/me} — 내 초대 코드와 코드 넣기 가능 여부</li>
 *   <li>{@code POST /v2/invite/redeem} {@code {code}} — 받은 코드 넣기</li>
 * </ul>
 */
@Tag(name = "v2-invite")
@RestController
@RequestMapping("/v2/invite")
@Access(AccessLevel.PROTECTED)
class InviteController {
    private final InviteService service;
    private final AccessGate auth;
    private final FixedWindowRateLimiter limiter;

    InviteController(InviteService service, AccessGate auth, FixedWindowRateLimiter limiter) {
        this.service = service;
        this.auth = auth;
        this.limiter = limiter;
    }

    @Operation(summary = "Get My Invite", description = "내 초대 코드와 코드 넣기 가능 여부. 기능이 꺼져 있으면 404 invite_unavailable.")
    @ApiResponse(responseCode = "200", description = "OK")
    @GetMapping("/me")
    InviteMe inviteMe(HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        return service.view(user);
    }

    @Operation(summary = "Redeem Invite Code", description = "받은 초대 코드를 넣는다. 한 사람이 1분에 10번까지다.")
    @ApiResponse(responseCode = "200", description = "Successful Response", useReturnTypeSchema = true)
    @PostMapping("/redeem")
    InviteMe redeemInvite(
            @Valid @RequestBody InviteRedeemRequest body,
            HttpServletRequest request,
            HttpServletResponse response) {
        noStore(response);
        AuthenticatedUser user = auth.gatedUser(request);
        // 코드 맞히기를 막는다 — 한 사람이 1분에 10번까지.
        refuseIf(!limiter.allow("invite-redeem:" + user.id(), 10), 429, "rate limit exceeded");
        return service.redeem(user, body.code());
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }
}
