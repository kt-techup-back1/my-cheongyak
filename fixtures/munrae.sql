-- Local and isolated test fixture from the approved getAnnouncement 200 example.
BEGIN;
LOCK TABLE announcement, notice_complex, housing_model, announcement_supply, announcement_schedule
    IN SHARE ROW EXCLUSIVE MODE;

DO $fixture$
BEGIN
    IF EXISTS (SELECT 1 FROM announcement WHERE id = 1024 AND notice_fingerprint = 'fixture:2026000560') THEN
        RETURN;
    END IF;
    INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, notice_date,
        official_url, source_address, source_status, revision, notice_fingerprint, updated_at, last_seen_at,
        housing_classification, housing_type)
    VALUES
        (1024, 'CHEONGYAKHOME', '2026000560', '2026000560', '해링턴 플레이스 문래', 'SEOUL', '2026-11-13', 'https://www.xn--hj2b8hr9b52bo7rgihfns6hhx0a.com/assets/pdf/%EC%9E%85%EC%A3%BC%EC%9E%90%EB%AA%A8%EC%A7%91%EA%B3%B5%EA%B3%A0_%EC%B6%95%EC%95%BD.pdf#page=1', '서울특별시 영등포구 문래동3가 27-1번지 일원', 'ACTIVE', 1, 'fixture:2026000560', '2026-12-08T00:00:00+09:00', '2026-12-08T00:00:00+09:00', 'PRIVATE', 'PRIVATE_APT');
    INSERT INTO notice_complex (id, announcement_id, complex_key, association_status, name, address)
    VALUES
        (1101, 1024, '2026000560', 'VERIFIED', '해링턴 플레이스 문래', '서울특별시 영등포구 문래동3가 27-1번지 일원');
    INSERT INTO announcement_supply (id, announcement_id, type)
    VALUES
        (2050, 1024, 'GENERAL'),
        (2051, 1024, 'INSTITUTION_RECOMMENDATION'),
        (2052, 1024, 'MULTI_CHILD'),
        (2053, 1024, 'NEWLYWED'),
        (2054, 1024, 'ELDERLY_PARENT_SUPPORT'),
        (2055, 1024, 'FIRST_TIME_BUYER'),
        (2056, 1024, 'NEWBORN');
    INSERT INTO housing_model (id, announcement_id, notice_complex_id, model_key, model_no, name,
        exclusive_area_m2, top_price_won, special_household_total, source_supply_counts)
    VALUES
        (3101, 1024, 1101, '01', '01', '084.9409A', 84.9409, 1827000000, 59, '{"SUPLY_HSHLDCO":51,"INSTT_RECOMEND_HSHLDCO":11,"MNYCH_HSHLDCO":11,"NWWDS_HSHLDCO":16,"OLD_PARNTS_SUPORT_HSHLDCO":3,"LFE_FRST_HSHLDCO":7,"NWBB_HSHLDCO":11}'),
        (3102, 1024, 1101, '02', '02', '084.9708B', 84.9708, 1785000000, 29, '{"SUPLY_HSHLDCO":25,"INSTT_RECOMEND_HSHLDCO":5,"MNYCH_HSHLDCO":5,"NWWDS_HSHLDCO":8,"OLD_PARNTS_SUPORT_HSHLDCO":2,"LFE_FRST_HSHLDCO":4,"NWBB_HSHLDCO":5}'),
        (3103, 1024, 1101, '03', '03', '084.9894C', 84.9894, 1775000000, 29, '{"SUPLY_HSHLDCO":25,"INSTT_RECOMEND_HSHLDCO":5,"MNYCH_HSHLDCO":5,"NWWDS_HSHLDCO":8,"OLD_PARNTS_SUPORT_HSHLDCO":2,"LFE_FRST_HSHLDCO":4,"NWBB_HSHLDCO":5}');
    INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
    VALUES
        (1024, 3101, 2050, 51, 'CONFIRMED'),
        (1024, 3101, 2051, 11, 'CONFIRMED'),
        (1024, 3101, 2052, 11, 'CONFIRMED'),
        (1024, 3101, 2053, 16, 'CONFIRMED'),
        (1024, 3101, 2054, 3, 'CONFIRMED'),
        (1024, 3101, 2055, 7, 'CONFIRMED'),
        (1024, 3101, 2056, 11, 'CONFIRMED'),
        (1024, 3102, 2050, 25, 'CONFIRMED'),
        (1024, 3102, 2051, 5, 'CONFIRMED'),
        (1024, 3102, 2052, 5, 'CONFIRMED'),
        (1024, 3102, 2053, 8, 'CONFIRMED'),
        (1024, 3102, 2054, 2, 'CONFIRMED'),
        (1024, 3102, 2055, 4, 'CONFIRMED'),
        (1024, 3102, 2056, 5, 'CONFIRMED'),
        (1024, 3103, 2050, 25, 'CONFIRMED'),
        (1024, 3103, 2051, 5, 'CONFIRMED'),
        (1024, 3103, 2052, 5, 'CONFIRMED'),
        (1024, 3103, 2053, 8, 'CONFIRMED'),
        (1024, 3103, 2054, 2, 'CONFIRMED'),
        (1024, 3103, 2055, 4, 'CONFIRMED'),
        (1024, 3103, 2056, 5, 'CONFIRMED');
    INSERT INTO announcement_schedule (id, announcement_id, event_key, supply_id, type, starts_on, ends_on, area)
    VALUES
        (4101, 1024, 'RECEIPT:ALL', NULL, 'RECEIPT', '2026-11-23', '2026-11-26', NULL),
        (4102, 1024, 'SPECIAL_RECEIPT:ALL', NULL, 'SPECIAL_RECEIPT', '2026-11-23', '2026-11-23', NULL),
        (4103, 1024, 'PRIORITY_1_RECEIPT:LOCAL', 2050, 'PRIORITY_1_RECEIPT', '2026-11-24', '2026-11-24', 'LOCAL'),
        (4104, 1024, 'PRIORITY_1_RECEIPT:OTHER_AREA', 2050, 'PRIORITY_1_RECEIPT', '2026-11-25', '2026-11-25', 'OTHER_AREA'),
        (4105, 1024, 'PRIORITY_2_RECEIPT:LOCAL', 2050, 'PRIORITY_2_RECEIPT', '2026-11-26', '2026-11-26', 'LOCAL'),
        (4106, 1024, 'PRIORITY_2_RECEIPT:OTHER_AREA', 2050, 'PRIORITY_2_RECEIPT', '2026-11-26', '2026-11-26', 'OTHER_AREA'),
        (4107, 1024, 'WINNER:ALL', NULL, 'WINNER', '2026-12-02', '2026-12-02', NULL),
        (4108, 1024, 'CONTRACT:ALL', NULL, 'CONTRACT', '2026-12-14', '2026-12-16', NULL);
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
