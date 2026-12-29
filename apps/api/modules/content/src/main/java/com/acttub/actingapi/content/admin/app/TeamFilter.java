package com.acttub.actingapi.content.admin.app;

import java.util.List;

/**
 * 팀으로 볼 계정. 이메일 목록과, 이메일이 없는 게스트를 위한 가명 목록(md5(user_id) 앞 8자리) 둘로 정한다.
 */
public record TeamFilter(List<String> emails, List<String> actors) {
}
