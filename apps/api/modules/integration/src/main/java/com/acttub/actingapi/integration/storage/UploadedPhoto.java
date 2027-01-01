package com.acttub.actingapi.integration.storage;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.platform.web.ApiException;

/**
 * 기기가 서명 주소로 올린 사진 객체에서 촬영 정보를 지운다({@link PhotoMetadata}). 프로필·포트폴리오·게시판이 올리기를 마칠 때와, 이미
 * 올라간 사진을 정리하는 일이 부른다. 고칠 것이 없으면 다시 쓰지 않으므로 몇 번을 불러도 같은 결과다.
 */
public final class UploadedPhoto {

    public enum Outcome { CLEAN, CLEANED, UNREADABLE }

    /**
     * 사진 한 장(최대 {@link PhotoUploadType#MAX_BYTES})을 통째로, 영상은 목차와 고칠 조각을 메모리에 올리므로 한꺼번에 이만큼만 한다.
     * 영상을 살필 때({@link UploadedVideo})도 같은 자리를 쓴다.
     */
    static final Semaphore SLOTS = new Semaphore(4, true);
    /**
     * 받는 사진의 가로×세로 한도. 앱은 긴 변을 1600이나 2048로 줄여 올리므로(최대 약 420만) 앱의 사진은 걸리지 않고, 휴대전화가 기본으로
     * 찍는 2,400만 화소 원본도 들어온다. 이만한 사진을 펼치면 보는 기기에서 약 100MB 다. 파일 크기 한도만으로는 작게 압축한 아주 큰
     * 그림을 막지 못한다.
     */
    static final long MAX_PIXELS = 25_000_000;
    /** 자리를 기다리는 한도. 앞의 일이 막혀도 요청 스레드가 줄줄이 묶이지 않는다. */
    static final Duration WAIT = Duration.ofSeconds(10);

    private UploadedPhoto() {
    }

    /**
     * 회원이 방금 올린 사진을 받을 수 있는지 보고, 받을 것이면 촬영 정보를 지운다.
     *
     * @param sizeBytes 저장소에서 방금 확인한 크기
     * @return 사진으로 읽히지 않거나 {@link #MAX_PIXELS} 를 넘으면 {@code false}
     * @throws ApiException {@link #removeMetadata} 와 같다
     */
    public static boolean accept(ObjectStorage storage, String objectKey, String mimeType, long sizeBytes) {
        return removeMetadata(storage, objectKey, mimeType, sizeBytes, MAX_PIXELS, WAIT) != Outcome.UNREADABLE;
    }

    /**
     * 이미 받은 사진의 촬영 정보를 지운다. 화소 수는 보지 않는다.
     *
     * @param sizeBytes 저장소에서 방금 확인한 크기
     * @throws ApiException 자리가 {@link #WAIT} 안에 나지 않았다(503 {@code photo_check_busy}). 파일 탓이 아니므로 다시 하면 된다
     */
    public static Outcome removeMetadata(ObjectStorage storage, String objectKey, String mimeType, long sizeBytes) {
        return removeMetadata(storage, objectKey, mimeType, sizeBytes, Long.MAX_VALUE, WAIT);
    }

    static Outcome removeMetadata(
            ObjectStorage storage, String objectKey, String mimeType, long sizeBytes, long maxPixels, Duration wait) {
        if (sizeBytes <= 0 || sizeBytes > PhotoUploadType.MAX_BYTES) {
            return Outcome.UNREADABLE;
        }
        Exception busy = acquire(wait);
        if (busy != null) {
            throw ApiException.unexpected(503, "photo_check_busy", busy);
        }
        try {
            byte[] photo = storage.readHead(objectKey, (int) sizeBytes);
            PhotoMetadata cleaned = PhotoMetadata.clean(photo);
            if (cleaned.pixels() > maxPixels) {
                return Outcome.UNREADABLE;
            }
            if (!cleaned.changed()) {
                return Outcome.CLEAN;
            }
            storage.upload(objectKey, mimeType, photo);
            return Outcome.CLEANED;
        } catch (PhotoMetadata.Unreadable broken) {
            return Outcome.UNREADABLE;
        } finally {
            SLOTS.release();
        }
    }

    /** 자리를 하나 잡는다. 못 잡으면 까닭을 돌려준다. */
    static Exception acquire(Duration wait) {
        try {
            return SLOTS.tryAcquire(wait.toNanos(), TimeUnit.NANOSECONDS) ? null : new TimeoutException("check slots are full");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return interrupted;
        }
    }
}
