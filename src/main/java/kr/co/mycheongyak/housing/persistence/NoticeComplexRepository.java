package kr.co.mycheongyak.housing.persistence;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 수집이 단지 행을 저장·갱신하고, COMPLETE에서 비게 된 자동 생성(NOTICE_GROUP) 단지만 삭제합니다.
 */
public interface NoticeComplexRepository extends Repository<NoticeComplex, Long> {
    List<NoticeComplex> findByAnnouncementId(Long announcementId);

    NoticeComplex save(NoticeComplex row);

    void delete(NoticeComplex row);

    /**
     * 좌표가 없는 공개 공고의 단지입니다. 한 번도 확인하지 않은 단지와 최신 공고를 먼저 읽습니다.
     *
     * @param retryBefore 위치를 정하지 못한 단지는 확인 시각이 이보다 이를 때만 다시 포함합니다
     */
    @Query("""
            select new kr.co.mycheongyak.housing.persistence.NoticeComplexRepository$MissingCoordinates(
                c.id, a.id, a.source, a.region, c.name, c.address, c.coordinateVerifiedAt)
            from NoticeComplex c, Announcement a
            where c.announcementId = a.id and a.source in :sources and a.region in :regions
              and a.sourceStatus = 'ACTIVE' and a.supersededByAnnouncementId is null
              and c.latitude is null and c.address <> ''
              and (c.coordinateVerifiedAt is null or c.coordinateVerifiedAt < :retryBefore)
            order by case when c.coordinateVerifiedAt is null then 0 else 1 end, a.id desc, c.id
            """)
    List<MissingCoordinates> findMissingCoordinates(@Param("sources") Collection<String> sources,
                                                    @Param("regions") Collection<String> regions,
                                                    @Param("retryBefore") OffsetDateTime retryBefore, Limit limit);

    /** @param checkedAt 위치를 정하지 못한 마지막 확인 시각. 확인한 적이 없으면 null */
    record MissingCoordinates(Long complexId, Long announcementId, String source, String region,
                              String name, String address, OffsetDateTime checkedAt) { }
}
