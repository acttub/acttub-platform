package com.acttub.actingapi.community.challenge;

/** 공유 링크에 공개할 수 있는 작품·대사·배역만 읽는다. */
record PublicEntry(String work, String line, String character) {}
