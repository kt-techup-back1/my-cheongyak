-- Local, demo and isolated test fixture from the approved getAnnouncement 200 example.
-- 시퀀스를 바꿀 수 있는 계정(내 PC·테스트의 소유자)은 고정 ID(1024, 2050, 3101 등)로 넣습니다.
-- 배포 앱 계정(scripts/prod/01-grants.sql)은 시퀀스를 못 올리므로 자동 번호를 그대로 씁니다.
-- 고정 ID로 넣으면 나중에 수집한 공고의 자동 번호가 같은 값에 닿아 기본 키가 충돌하기 때문입니다.
BEGIN;
LOCK TABLE announcement, notice_complex, housing_model, announcement_supply, announcement_schedule
    IN SHARE ROW EXCLUSIVE MODE;

DO $fixture$
DECLARE
    fixed_ids boolean := (SELECT bool_and(has_sequence_privilege(name, 'SELECT') AND has_sequence_privilege(name, 'UPDATE'))
        FROM unnest(ARRAY['announcement_id_seq', 'notice_complex_id_seq', 'housing_model_id_seq',
            'announcement_supply_id_seq', 'announcement_schedule_id_seq']) AS name);
    notice bigint;
    complex bigint;
    supply_types text[] := ARRAY['GENERAL', 'INSTITUTION_RECOMMENDATION', 'MULTI_CHILD', 'NEWLYWED',
        'ELDERLY_PARENT_SUPPORT', 'FIRST_TIME_BUYER', 'NEWBORN'];
    supply bigint[]; -- supply[1] = 2050(GENERAL) ... supply[7] = 2056(NEWBORN)
    model bigint[];  -- model[1] = 3101 ... model[3] = 3103
BEGIN
    -- 수집이 같은 공고를 이미 저장했다면 그 공고를 그대로 둡니다.
    IF EXISTS (SELECT 1 FROM announcement
               WHERE fixed_ids AND id = 1024
                   OR source = 'CHEONGYAKHOME' AND house_manage_no = '2026000560' AND notice_no = '2026000560') THEN
        RETURN;
    END IF;
    INSERT INTO announcement (source, house_manage_no, notice_no, title, region, notice_date,
        official_url, source_address, source_status, revision, notice_fingerprint, updated_at, last_seen_at,
        housing_classification, housing_type)
    VALUES
        ('CHEONGYAKHOME', '2026000560', '2026000560', '해링턴 플레이스 문래', 'SEOUL', '2026-11-13', 'https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1', '서울특별시 영등포구 문래동3가 27-1번지 일원', 'ACTIVE', 1, 'fixture:2026000560', '2026-12-08T00:00:00+09:00', '2026-12-08T00:00:00+09:00', 'PRIVATE', 'PRIVATE_APT')
    RETURNING id INTO notice;
    IF fixed_ids THEN
        UPDATE announcement SET id = 1024 WHERE id = notice;
        notice := 1024;
    END IF;
    INSERT INTO notice_complex (announcement_id, complex_key, association_status, name, address)
    VALUES
        (notice, '2026000560', 'VERIFIED', '해링턴 플레이스 문래', '서울특별시 영등포구 문래동3가 27-1번지 일원')
    RETURNING id INTO complex;
    IF fixed_ids THEN
        UPDATE notice_complex SET id = 1101 WHERE id = complex;
        complex := 1101;
    END IF;
    INSERT INTO announcement_supply (announcement_id, type)
    VALUES
        (notice, 'GENERAL'),
        (notice, 'INSTITUTION_RECOMMENDATION'),
        (notice, 'MULTI_CHILD'),
        (notice, 'NEWLYWED'),
        (notice, 'ELDERLY_PARENT_SUPPORT'),
        (notice, 'FIRST_TIME_BUYER'),
        (notice, 'NEWBORN');
    IF fixed_ids THEN
        UPDATE announcement_supply SET id = 2049 + array_position(supply_types, type) WHERE announcement_id = notice;
    END IF;
    supply := ARRAY(SELECT id FROM announcement_supply WHERE announcement_id = notice
        ORDER BY array_position(supply_types, type));
    INSERT INTO housing_model (announcement_id, notice_complex_id, model_key, model_no, name,
        exclusive_area_m2, top_price_won, special_household_total, source_supply_counts)
    VALUES
        (notice, complex, '01', '01', '084.9409A', 84.9409, 1827000000, 59, '{"SUPLY_HSHLDCO":51,"INSTT_RECOMEND_HSHLDCO":11,"MNYCH_HSHLDCO":11,"NWWDS_HSHLDCO":16,"OLD_PARNTS_SUPORT_HSHLDCO":3,"LFE_FRST_HSHLDCO":7,"NWBB_HSHLDCO":11}'),
        (notice, complex, '02', '02', '084.9708B', 84.9708, 1785000000, 29, '{"SUPLY_HSHLDCO":25,"INSTT_RECOMEND_HSHLDCO":5,"MNYCH_HSHLDCO":5,"NWWDS_HSHLDCO":8,"OLD_PARNTS_SUPORT_HSHLDCO":2,"LFE_FRST_HSHLDCO":4,"NWBB_HSHLDCO":5}'),
        (notice, complex, '03', '03', '084.9894C', 84.9894, 1775000000, 29, '{"SUPLY_HSHLDCO":25,"INSTT_RECOMEND_HSHLDCO":5,"MNYCH_HSHLDCO":5,"NWWDS_HSHLDCO":8,"OLD_PARNTS_SUPORT_HSHLDCO":2,"LFE_FRST_HSHLDCO":4,"NWBB_HSHLDCO":5}');
    IF fixed_ids THEN
        UPDATE housing_model SET id = 3100 + model_key::integer WHERE announcement_id = notice;
    END IF;
    model := ARRAY(SELECT id FROM housing_model WHERE announcement_id = notice ORDER BY model_key);
    INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
    VALUES
        (notice, model[1], supply[1], 51, 'CONFIRMED'),
        (notice, model[1], supply[2], 11, 'CONFIRMED'),
        (notice, model[1], supply[3], 11, 'CONFIRMED'),
        (notice, model[1], supply[4], 16, 'CONFIRMED'),
        (notice, model[1], supply[5], 3, 'CONFIRMED'),
        (notice, model[1], supply[6], 7, 'CONFIRMED'),
        (notice, model[1], supply[7], 11, 'CONFIRMED'),
        (notice, model[2], supply[1], 25, 'CONFIRMED'),
        (notice, model[2], supply[2], 5, 'CONFIRMED'),
        (notice, model[2], supply[3], 5, 'CONFIRMED'),
        (notice, model[2], supply[4], 8, 'CONFIRMED'),
        (notice, model[2], supply[5], 2, 'CONFIRMED'),
        (notice, model[2], supply[6], 4, 'CONFIRMED'),
        (notice, model[2], supply[7], 5, 'CONFIRMED'),
        (notice, model[3], supply[1], 25, 'CONFIRMED'),
        (notice, model[3], supply[2], 5, 'CONFIRMED'),
        (notice, model[3], supply[3], 5, 'CONFIRMED'),
        (notice, model[3], supply[4], 8, 'CONFIRMED'),
        (notice, model[3], supply[5], 2, 'CONFIRMED'),
        (notice, model[3], supply[6], 4, 'CONFIRMED'),
        (notice, model[3], supply[7], 5, 'CONFIRMED');
    INSERT INTO announcement_schedule (announcement_id, event_key, supply_id, type, starts_on, ends_on, area)
    VALUES
        (notice, 'RECEIPT:ALL', NULL, 'RECEIPT', '2026-11-23', '2026-11-26', NULL),
        (notice, 'SPECIAL_RECEIPT:ALL', NULL, 'SPECIAL_RECEIPT', '2026-11-23', '2026-11-23', NULL),
        (notice, 'PRIORITY_1_RECEIPT:LOCAL', supply[1], 'PRIORITY_1_RECEIPT', '2026-11-24', '2026-11-24', 'LOCAL'),
        (notice, 'PRIORITY_1_RECEIPT:OTHER_AREA', supply[1], 'PRIORITY_1_RECEIPT', '2026-11-25', '2026-11-25', 'OTHER_AREA'),
        (notice, 'PRIORITY_2_RECEIPT:LOCAL', supply[1], 'PRIORITY_2_RECEIPT', '2026-11-26', '2026-11-26', 'LOCAL'),
        (notice, 'PRIORITY_2_RECEIPT:OTHER_AREA', supply[1], 'PRIORITY_2_RECEIPT', '2026-11-26', '2026-11-26', 'OTHER_AREA'),
        (notice, 'WINNER:ALL', NULL, 'WINNER', '2026-12-02', '2026-12-02', NULL),
        (notice, 'CONTRACT:ALL', NULL, 'CONTRACT', '2026-12-14', '2026-12-16', NULL);
    IF NOT fixed_ids THEN
        RETURN;
    END IF;
    UPDATE announcement_schedule SET id = 4100 + array_position(ARRAY['RECEIPT:ALL', 'SPECIAL_RECEIPT:ALL',
        'PRIORITY_1_RECEIPT:LOCAL', 'PRIORITY_1_RECEIPT:OTHER_AREA', 'PRIORITY_2_RECEIPT:LOCAL',
        'PRIORITY_2_RECEIPT:OTHER_AREA', 'WINNER:ALL', 'CONTRACT:ALL'], event_key) WHERE announcement_id = notice;
    PERFORM setval('announcement_id_seq', greatest((SELECT max(id) FROM announcement),
        (SELECT last_value FROM announcement_id_seq)));
    PERFORM setval('notice_complex_id_seq', greatest((SELECT max(id) FROM notice_complex),
        (SELECT last_value FROM notice_complex_id_seq)));
    PERFORM setval('housing_model_id_seq', greatest((SELECT max(id) FROM housing_model),
        (SELECT last_value FROM housing_model_id_seq)));
    PERFORM setval('announcement_supply_id_seq', greatest((SELECT max(id) FROM announcement_supply),
        (SELECT last_value FROM announcement_supply_id_seq)));
    PERFORM setval('announcement_schedule_id_seq', greatest((SELECT max(id) FROM announcement_schedule),
        (SELECT last_value FROM announcement_schedule_id_seq)));
END
$fixture$;
COMMIT;
