package com.acttub.actingapi.feature.appversion.adapter.db;

import java.time.Instant;
import java.util.List;

import com.acttub.actingapi.feature.appversion.schema.AppMinVersionEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code app_min_versions} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 올리기는 지금 최소 판이 기대한 값일 때만 바꾸는 조건부
 * UPDATE 라 영향 행 수가 「내가 올렸는지」를 말한다 — 겹쳐 뜬 컨테이너가 같이 돌아도 한 번만 오른다.
 */
interface AppMinVersionJpaRepository extends Repository<AppMinVersionEntity, String> {

    /** 플랫폼 한 줄. */
    interface Row {
        String getPlatform();

        String getMinimum();

        String getStoreVersion();

        Instant getStoreLiveSince();
    }

    @Query("""
            select v.platform as platform, v.minimum as minimum, v.storeVersion as storeVersion,
                   v.storeLiveSince as storeLiveSince
            from AppMinVersionEntity v
            """)
    List<Row> rows();

    /** 플랫폼 줄이 없으면 그 판을 지금 처음 본 것으로 넣는다. 이미 있으면 0행이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into AppMinVersionEntity (platform, storeVersion, storeLiveSince, updatedAt)
            values (:platform, :version, :now, :now)
            on conflict (platform) do nothing
            """)
    int insertSeen(String platform, String version, Instant now);

    /** 스토어 판이 바뀌었을 때만(또는 처음 본 시각이 없을 때만) 판과 처음 본 시각을 새로 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AppMinVersionEntity v
            set v.storeVersion = :version, v.storeLiveSince = :now, v.updatedAt = :now
            where v.platform = :platform
              and (v.storeVersion is null or v.storeVersion <> :version or v.storeLiveSince is null)
            """)
    int updateSeen(String platform, String version, Instant now);

    /** 아직 올린 적이 없을 때만 올린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AppMinVersionEntity v set v.minimum = :to, v.raisedAt = :now, v.updatedAt = :now
            where v.platform = :platform and v.minimum is null
            """)
    int raiseFromNone(String platform, String to, Instant now);

    /** 지금 최소 판이 {@code from} 일 때만 올린다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AppMinVersionEntity v set v.minimum = :to, v.raisedAt = :now, v.updatedAt = :now
            where v.platform = :platform and v.minimum = :from
            """)
    int raiseFrom(String platform, String from, String to, Instant now);
}
