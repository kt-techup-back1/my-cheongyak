-- 이슈 #212 k6 부하 테스트 기준선에서 확인된 조회 병목 해소용 보조 인덱스 (후보 A, 승인된 2개만 포함).
-- 1) housing_model_supply: PK가 (housing_model_id, supply_id)라 announcement_id 조회가 전체 Seq Scan을 타던 문제 해소.
-- 2) announcement: 전체 목록(region=null) 정렬·총건수 조회의 Seq Scan·디스크 정렬 해소.
CREATE INDEX housing_model_supply_announcement_idx
    ON housing_model_supply (announcement_id, supply_id);

CREATE INDEX announcement_latest_visible_idx
    ON announcement (notice_date DESC NULLS LAST, id DESC)
    WHERE superseded_by_announcement_id IS NULL AND source_status <> 'CANCELED_CONFIRMED';
