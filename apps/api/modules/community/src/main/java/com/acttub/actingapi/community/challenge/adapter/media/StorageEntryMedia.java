package com.acttub.actingapi.community.challenge.adapter.media;

import com.acttub.actingapi.community.challenge.app.EntryMedia;
import com.acttub.actingapi.integration.media.VideoProbe;
import com.acttub.actingapi.library.video.app.VideoStorage;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 참여작 영상을 저장소에서 직접 읽는다. 길이는 기기가 올릴 때 적은 값이 아니라 ffprobe 가 객체의 머리를 읽어 잰
 * 값이다(challenge.entry "서버가 실제 길이 확인"). 짧은 재생 주소로 읽으므로 파일 전체를 받지 않는다.
 */
@Component
class StorageEntryMedia implements EntryMedia {
    private static final int PROBE_URL_SECONDS = 120;
    private static final int PLAYBACK_SECONDS = 600;

    private final VideoStorage storage;
    private final VideoProbe probe;

    @Autowired
    StorageEntryMedia(VideoStorage storage) { this(storage, new VideoProbe()); }

    StorageEntryMedia(VideoStorage storage, VideoProbe probe) {
        this.storage = storage; this.probe = probe;
    }

    @Override
    public int durationMs(String objectKey) {
        storage.requireConfigured();
        String url = storage.presignPlayback(objectKey, PROBE_URL_SECONDS);
        if (url == null) throw new IllegalStateException("video storage is unavailable");
        try {
            return probe.durationMs(url);
        } catch (VideoProbe.Unusable unusable) {
            // 객체가 없거나, 영상으로 읽히지 않거나, 화면이 너무 큰 영상은 참여할 수 없다.
            throw new ApiException(422, "video_not_ready");
        }
    }

    @Override
    public String playbackUrl(String objectKey) { return storage.presignPlayback(objectKey, PLAYBACK_SECONDS); }
}
