package kr.co.mycheongyak.housing.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** 수동 실행의 요청 행을 실제 쓰기 트랜잭션 끝까지 잠급니다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class ManualImportFence {
    private final JdbcTemplate jdbc;

    ManualImportFence(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lockSource(String source) {
        jdbc.queryForObject("select 1 from pg_advisory_xact_lock(hashtext('announcement-import'), hashtext(?))",
                Integer.class, "청약홈".equals(source) ? "CHEONGYAKHOME" : source);
    }

    public boolean lock(long requestId, UUID token) {
        return !jdbc.queryForList("""
                select id from announcement_sync_request
                where id = ? and execution_token = ? and status = 'RUNNING'
                for update
                """, Long.class, requestId, token).isEmpty();
    }

    public boolean begin(long requestId, String stage, UUID writeToken) {
        return jdbc.update("""
                update announcement_sync_stage set write_token = ?
                where sync_request_id = ? and stage = ? and write_token is null
                """, writeToken, requestId, stage) == 1;
    }

    public boolean hasStage(long requestId, String stage, UUID writeToken) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from announcement_sync_stage
                where sync_request_id = ? and stage = ? and (?::uuid is null or write_token = ?))
                """, Boolean.class, requestId, stage, writeToken, writeToken));
    }
}
