-- #258: 수동 수집 원천에 LH 일반·사전청약을 추가합니다. 기존 요청과 단계 기록은 바뀌지 않습니다.
ALTER TABLE announcement_sync_request
    DROP CONSTRAINT announcement_sync_request_source_check,
    ADD CONSTRAINT announcement_sync_request_source_check
        CHECK (source IN ('APPLYHOME', 'MYHOME', 'LH', 'LH_PRESUBSCRIPTION'));

ALTER TABLE announcement_sync_stage
    DROP CONSTRAINT announcement_sync_stage_stage_check,
    ADD CONSTRAINT announcement_sync_stage_stage_check
        CHECK (stage IN ('APPLYHOME_MAIN', 'APPLYHOME_REMAINING', 'APPLYHOME_OPTIONAL',
                         'MYHOME_MAIN', 'LH_NEW', 'LH_DETAIL', 'LH_SUPPLY', 'LH_PRESUBSCRIPTION'));

-- MYHOME은 마이홈 주 수집이 보류된 동안 LH와 같은 수집을 실행하므로 진행 중 1건 자리를 함께 씁니다.
DROP INDEX announcement_sync_request_active_source_key;
CREATE UNIQUE INDEX announcement_sync_request_active_source_key
    ON announcement_sync_request ((CASE source WHEN 'MYHOME' THEN 'LH' ELSE source END))
    WHERE status IN ('QUEUED', 'RUNNING');
