package com.acttub.actingapi.community.community;

import java.util.UUID;

/** 글에 붙은 사진 한 장. {@link CommunityImageService#viewUrl}이 볼 때마다 객체 키로 서명한 주소를 만든다. */
record PostImage(UUID id, String objectKey) {
}
