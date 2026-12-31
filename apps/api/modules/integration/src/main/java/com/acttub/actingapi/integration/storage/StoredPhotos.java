package com.acttub.actingapi.integration.storage;

import java.util.List;

/** 회원이 올린 사진의 객체 키를 아는 쪽(프로필·포트폴리오·게시판). 이미 올라간 사진의 촬영 정보를 지우는 일이 묻는다. */
public interface StoredPhotos {

    /** 올리기를 마친 사진 전부. */
    List<String> photoKeys();
}
