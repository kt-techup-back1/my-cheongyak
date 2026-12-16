package kr.co.mycheongyak.housing.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 같은 원천·지역의 정정 계보 연결을 직렬화하고 순환을 거부합니다. */
@Repository
public class AnnouncementLineageRepository {
    private static final int MAX_CHAIN_DEPTH = 20;

    private final JdbcTemplate jdbc;

    public AnnouncementLineageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 정규화된 직전 공고와 새 공고의 관계를 저장합니다. 호출자는 원천 근거로 두 공고를 먼저 식별합니다.
     * 같은 방향의 재시도는 변경 없이 성공하고, 이미 연결된 다른 분기는 거부합니다.
     *
     * @param source 두 공고의 공통 원천
     * @param region 두 공고의 공통 지역
     * @param previousId 직전 공고 ID
     * @param replacementId 새 공고 ID
     * @return 실제로 새 연결을 저장했으면 true
     * @throws LineageConflictException 요청한 연결을 안전하게 저장할 수 없으면 발생
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean link(String source, String region, long previousId, long replacementId) {
        if (previousId <= 0 || replacementId <= 0 || previousId == replacementId) {
            throw new LineageConflictException("정정공고와 직전 공고는 서로 다른 유효한 공고여야 합니다.");
        }
        jdbc.queryForObject("select 1 from pg_advisory_xact_lock(hashtext(?))", Integer.class,
                "announcement_lineage:" + source + ":" + region);

        var rows = jdbc.query("""
                select id, superseded_by_announcement_id from announcement
                where source = ? and region = ? and id in (?, ?)
                order by id for update
                """, (rs, row) -> new LockedNotice(rs.getLong("id"),
                        rs.getObject("superseded_by_announcement_id", Long.class)),
                source, region, previousId, replacementId);
        if (rows.size() != 2) {
            throw new LineageConflictException("같은 원천과 지역에서 두 공고를 찾을 수 없습니다.");
        }
        // SELECT FOR UPDATE의 결과는 ID 순서입니다. 이전 공고가 먼저 수집됐다고 가정하지 않습니다.
        var previous = rows.getFirst().id() == previousId ? rows.getFirst() : rows.getLast();
        if (previous.replacementId() != null) {
            if (previous.replacementId() == replacementId) {
                return false;
            }
            throw new LineageConflictException("직전 공고에 다른 정정공고가 연결돼 있습니다.");
        }

        Boolean unsafeChain = jdbc.queryForObject("""
                with recursive chain(id, next_id, path, depth, repeated) as (
                    select id, superseded_by_announcement_id, array[id], 1, false
                    from announcement where id = ?
                    union all
                    select a.id, a.superseded_by_announcement_id, c.path || a.id, c.depth + 1, a.id = any(c.path)
                    from chain c join announcement a on a.id = c.next_id
                    where not c.repeated and c.depth < ?
                )
                select exists (
                    select 1 from chain where id = ? or repeated or (depth = ? and next_id is not null)
                )
                """, Boolean.class, replacementId, MAX_CHAIN_DEPTH, previousId, MAX_CHAIN_DEPTH);
        if (Boolean.TRUE.equals(unsafeChain)) {
            throw new LineageConflictException("정정공고 계보의 순환 또는 최대 탐색 깊이 초과입니다.");
        }
        jdbc.update("update announcement set superseded_by_announcement_id = ? where id = ?", replacementId, previousId);
        return true;
    }

    public void lockPromotion(long announcementId) {
        jdbc.queryForObject("select 1 from pg_advisory_xact_lock(hashtext('announcement_promotion'), hashint8(?))",
                Integer.class, announcementId);
    }

    /** 정정 대상과 직전 공고를 포함한 계보를 최대 20단계까지 읽습니다. */
    public java.util.List<Long> findAncestry(long announcementId) {
        return jdbc.queryForList("""
                with recursive ancestry(id, depth) as (
                    select id, 0 from announcement where id = ?
                    union all
                    select a.id, chain.depth + 1 from announcement a
                    join ancestry chain on a.superseded_by_announcement_id = chain.id
                    where chain.depth < ?
                )
                select distinct id from ancestry order by id
                """, Long.class, announcementId, MAX_CHAIN_DEPTH);
    }

    /** 대상이 일치하지 않거나 계보 충돌로 연결이 거절됐습니다. */
    public static final class LineageConflictException extends RuntimeException {
        private LineageConflictException(String message) {
            super(message);
        }
    }

    private record LockedNotice(long id, Long replacementId) {
    }
}
