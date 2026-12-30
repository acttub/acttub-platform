package com.acttub.actingapi.community.community;

import java.util.List;

/**
 * 한 번에 실어 보낼 만큼과, 그다음을 이어 달라고 할 때 쓸 표.
 *
 * <p>{@code nextCursor}가 {@code null}이면 마지막 묶음이다. 커서 속 정렬 키는 저장소만 읽고
 * 서비스와 컨트롤러는 커서를 문자열로 전달한다.
 */
record Page<T>(List<T> items, String nextCursor) {
}
