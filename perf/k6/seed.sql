-- 이슈 #212 k6 부하 테스트용 결정적 합성 데이터 생성 스크립트.
-- 공개 DB나 백업에서 복사하지 않으며, 고정 시드(0.212)로 재현 가능한 합성 공고를 생성합니다.
-- 사용 예: psql -U mycheongyak -d mycheongyak -v notice_count=1200 -f seed.sql
\set ON_ERROR_STOP on
\if :{?notice_count}
\else
\set notice_count 1200
\endif

CREATE EXTENSION IF NOT EXISTS pg_stat_statements;

BEGIN;

TRUNCATE TABLE
    housing_model_supply,
    announcement_schedule,
    housing_model,
    announcement_supply,
    notice_complex,
    announcement,
    guest_draft
RESTART IDENTITY CASCADE;

SELECT setseed(0.212);

-- 1) 공고 생성 (:notice_count 건)
-- 분포:
--   지역: GYEONGGI 65%, SEOUL 35%
--   상태: ACTIVE 92%, MISSING_UNCONFIRMED 5%, CANCELED_CONFIRMED 3%
--   주택유형: PRIVATE_APT 70%, PUBLIC_SALE 12%, OFFICETEL_URBAN 8%, HAPPY_RENTAL 5%, NATIONAL_RENTAL 5%
--   모집유형: MAIN 90%, REMAINING 10% (POST_UNRANKED 6%, OPTIONAL_SUPPLY 4%)
--   일정 구분(기준일 2026-12-26): CLOSED 60%, OPEN 25%, UPCOMING 15%
WITH raw AS (
    SELECT
        gs AS seq,
        random() AS r_region,
        random() AS r_status,
        random() AS r_htype,
        random() AS r_rec,
        random() AS r_sched,
        random() AS r_day,
        random() AS r_reg
    FROM generate_series(1, :notice_count) AS gs
),
shaped AS (
    SELECT
        seq,
        CASE WHEN r_region < 0.35 THEN 'SEOUL' ELSE 'GYEONGGI' END AS region,
        CASE
            WHEN r_status < 0.92 THEN 'ACTIVE'
            WHEN r_status < 0.97 THEN 'MISSING_UNCONFIRMED'
            ELSE 'CANCELED_CONFIRMED'
        END AS source_status,
        CASE
            WHEN r_htype < 0.70 THEN 'PRIVATE_APT'
            WHEN r_htype < 0.82 THEN 'PUBLIC_SALE'
            WHEN r_htype < 0.90 THEN 'OFFICETEL_URBAN'
            WHEN r_htype < 0.95 THEN 'HAPPY_RENTAL'
            ELSE 'NATIONAL_RENTAL'
        END AS housing_type,
        CASE WHEN r_rec < 0.90 THEN 'MAIN' ELSE 'REMAINING' END AS recruitment_type,
        CASE
            WHEN r_rec < 0.90 THEN NULL
            WHEN r_rec < 0.96 THEN 'POST_UNRANKED'
            ELSE 'OPTIONAL_SUPPLY'
        END AS remaining_supply_kind,
        CASE
            WHEN r_sched < 0.60 THEN 'CLOSED'
            WHEN r_sched < 0.85 THEN 'OPEN'
            ELSE 'UPCOMING'
        END AS sched_bucket,
        r_day,
        r_reg
    FROM raw
),
dated AS (
    SELECT
        s.*,
        '2026' || lpad(seq::text, 6, '0') AS manage_no,
        CASE
            WHEN sched_bucket = 'CLOSED' THEN DATE '2026-12-26' - (20 + floor(r_day * 900)::int)
            WHEN sched_bucket = 'OPEN' THEN DATE '2026-12-26' - (5 + floor(r_day * 10)::int)
            ELSE DATE '2026-12-26' - floor(r_day * 4)::int
        END AS notice_date,
        CASE
            WHEN housing_type IN ('PRIVATE_APT', 'OFFICETEL_URBAN') THEN 'PRIVATE'
            ELSE 'NATIONAL'
        END AS housing_classification
    FROM shaped s
)
INSERT INTO announcement (
    source, house_manage_no, notice_no, title, region, notice_date,
    official_url, source_address, source_status, cancellation_evidence,
    revision, notice_fingerprint, updated_at, last_seen_at,
    missing_fields, housing_classification, housing_area_codes,
    speculative_overheated, adjustment_area,
    housing_type, recruitment_type, remaining_supply_kind
)
SELECT
    '청약홈',
    manage_no,
    manage_no,
    CASE WHEN region = 'SEOUL' THEN '서울 합성단지 ' ELSE '경기 합성단지 ' END
        || seq || '차 '
        || CASE housing_type
            WHEN 'PRIVATE_APT' THEN '더파크'
            WHEN 'PUBLIC_SALE' THEN '뉴홈'
            WHEN 'OFFICETEL_URBAN' THEN '시티뷰'
            WHEN 'HAPPY_RENTAL' THEN '행복주택'
            ELSE '국민임대'
           END,
    region,
    notice_date,
    'https://example.invalid/notices/' || manage_no,
    CASE WHEN region = 'SEOUL'
        THEN '서울특별시 영등포구 합성로 ' || (100 + (seq % 800))
        ELSE '경기도 성남시 분당구 합성대로 ' || (100 + (seq % 800))
    END,
    source_status,
    CASE WHEN source_status = 'CANCELED_CONFIRMED' THEN
        jsonb_build_object(
            'key', jsonb_build_object('houseManageNo', manage_no, 'noticeNo', manage_no),
            'entireNotice', true,
            'officialUrl', 'https://example.invalid/notices/' || manage_no || '/cancel',
            'publishedOn', to_char(notice_date, 'YYYY-MM-DD'),
            'verifiedAt', '2026-12-26T00:00:00+09:00'
        )
    ELSE NULL END,
    1,
    'synth:' || manage_no,
    TIMESTAMPTZ '2026-12-26 09:00:00+09',
    TIMESTAMPTZ '2026-12-26 09:00:00+09',
    '[]'::jsonb,
    housing_classification,
    CASE WHEN region = 'SEOUL' THEN ARRAY['11'] ELSE ARRAY['41'] END,
    CASE WHEN region = 'SEOUL' AND r_reg < 0.15 THEN 'Y' ELSE 'N' END,
    CASE WHEN region = 'SEOUL' AND r_reg < 0.25 THEN 'Y' ELSE 'N' END,
    housing_type,
    recruitment_type,
    remaining_supply_kind
FROM dated
ORDER BY seq;

-- 2) 단지 생성 (공고당 1개, 좌표 검증 완료)
INSERT INTO notice_complex (
    announcement_id, complex_key, association_status, name, address,
    latitude, longitude, coordinate_source, coordinate_verified_at
)
SELECT
    a.id,
    a.house_manage_no,
    'VERIFIED',
    a.title,
    a.source_address,
    CASE WHEN a.region = 'SEOUL'
        THEN round((37.45 + ((a.id * 37 % 1000) / 1000.0) * 0.22)::numeric, 6)
        ELSE round((37.15 + ((a.id * 37 % 1000) / 1000.0) * 0.65)::numeric, 6)
    END,
    CASE WHEN a.region = 'SEOUL'
        THEN round((126.80 + ((a.id * 53 % 1000) / 1000.0) * 0.35)::numeric, 6)
        ELSE round((126.65 + ((a.id * 53 % 1000) / 1000.0) * 0.85)::numeric, 6)
    END,
    'SYNTHETIC',
    TIMESTAMPTZ '2026-12-26 09:00:00+09'
FROM announcement a;

-- 3) 공급 유형 생성
-- PRIVATE_APT + MAIN: 7종, 그 외: 2종
INSERT INTO announcement_supply (announcement_id, type)
SELECT a.id, t.supply_type
FROM announcement a
CROSS JOIN LATERAL (
    SELECT unnest(
        CASE
            WHEN a.housing_type = 'PRIVATE_APT' AND a.recruitment_type = 'MAIN' THEN
                ARRAY['GENERAL', 'FIRST_TIME_BUYER', 'NEWLYWED', 'NEWBORN',
                      'MULTI_CHILD', 'ELDERLY_PARENT_SUPPORT', 'INSTITUTION_RECOMMENDATION']
            ELSE
                ARRAY['GENERAL', 'SPECIAL_OTHER']
        END
    ) AS supply_type
) t;

-- 4) 주택형 생성 (공고당 2~6개, 평균 4개)
WITH area_pool AS (
    SELECT * FROM (VALUES
        (1, '059.9200A', 59.9200::numeric,  820000000::bigint),
        (2, '074.8500A', 74.8500::numeric, 1050000000::bigint),
        (3, '084.9409A', 84.9409::numeric, 1320000000::bigint),
        (4, '084.9708B', 84.9708::numeric, 1290000000::bigint),
        (5, '101.4200A', 101.4200::numeric, 1650000000::bigint),
        (6, '114.8800A', 114.8800::numeric, 1980000000::bigint)
    ) AS v(idx, mname, area_m2, base_price)
)
INSERT INTO housing_model (
    announcement_id, notice_complex_id, model_key, model_no, name,
    exclusive_area_m2, top_price_won, special_household_total, source_supply_counts
)
SELECT
    a.id,
    c.id,
    lpad(ap.idx::text, 2, '0'),
    lpad(ap.idx::text, 2, '0'),
    ap.mname,
    ap.area_m2,
    CASE WHEN a.region = 'SEOUL' THEN ap.base_price ELSE (ap.base_price * 75 / 100) END,
    25,
    '{"SUPLY_HSHLDCO":20,"LFE_FRST_HSHLDCO":5,"NWWDS_HSHLDCO":8,"NWBB_HSHLDCO":6,"MNYCH_HSHLDCO":4,"OLD_PARNTS_SUPORT_HSHLDCO":2}'::jsonb
FROM announcement a
JOIN notice_complex c ON c.announcement_id = a.id
JOIN area_pool ap ON ap.idx <= (2 + (a.id % 5));

-- 5) 주택형-공급 수량 매핑 생성
INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, status, household_count)
SELECT
    m.announcement_id,
    m.id,
    s.id,
    'CONFIRMED',
    CASE WHEN s.type = 'GENERAL' THEN 20 + ((m.id + s.id) % 30)
         ELSE 3 + ((m.id + s.id) % 12)
    END
FROM housing_model m
JOIN announcement_supply s ON s.announcement_id = m.announcement_id;

-- 6) 일정 생성 (공고당 8개: 접수 6 + 당첨 1 + 계약 1)
-- 기준일(2026-12-26) 대비:
--   notice_date <= 2026-12-06 -> CLOSED (접수 종료 < 2026-12-26)
--   2026-12-07..2026-12-21   -> OPEN   (2026-12-24 ~ 2026-12-28)
--   >= 2026-12-22            -> UPCOMING (2027-01-04 ~ 2027-01-08)
WITH base_sched AS (
    SELECT
        a.id AS announcement_id,
        gen.id AS general_supply_id,
        CASE
            WHEN a.notice_date <= DATE '2026-12-06' THEN a.notice_date + 7
            WHEN a.notice_date <= DATE '2026-12-21' THEN DATE '2026-12-24'
            ELSE DATE '2027-01-04'
        END AS start_dt
    FROM announcement a
    JOIN announcement_supply gen ON gen.announcement_id = a.id AND gen.type = 'GENERAL'
)
INSERT INTO announcement_schedule (announcement_id, event_key, supply_id, type, starts_on, ends_on, area)
SELECT announcement_id, 'RECEIPT:ALL', NULL::bigint, 'RECEIPT', start_dt, start_dt + 3, NULL::text FROM base_sched
UNION ALL
SELECT announcement_id, 'SPECIAL_RECEIPT:ALL', NULL::bigint, 'SPECIAL_RECEIPT', start_dt, start_dt, NULL::text FROM base_sched
UNION ALL
SELECT announcement_id, 'PRIORITY_1_RECEIPT:LOCAL', general_supply_id, 'PRIORITY_1_RECEIPT', start_dt + 1, start_dt + 1, 'LOCAL' FROM base_sched
UNION ALL
SELECT announcement_id, 'PRIORITY_1_RECEIPT:OTHER_AREA', general_supply_id, 'PRIORITY_1_RECEIPT', start_dt + 2, start_dt + 2, 'OTHER_AREA' FROM base_sched
UNION ALL
SELECT announcement_id, 'PRIORITY_2_RECEIPT:LOCAL', general_supply_id, 'PRIORITY_2_RECEIPT', start_dt + 3, start_dt + 3, 'LOCAL' FROM base_sched
UNION ALL
SELECT announcement_id, 'PRIORITY_2_RECEIPT:OTHER_AREA', general_supply_id, 'PRIORITY_2_RECEIPT', start_dt + 3, start_dt + 3, 'OTHER_AREA' FROM base_sched
UNION ALL
SELECT announcement_id, 'WINNER:ALL', NULL::bigint, 'WINNER', start_dt + 10, start_dt + 10, NULL::text FROM base_sched
UNION ALL
SELECT announcement_id, 'CONTRACT:ALL', NULL::bigint, 'CONTRACT', start_dt + 20, start_dt + 22, NULL::text FROM base_sched;

COMMIT;

ANALYZE;

-- 생성 분포 요약 출력
SELECT 'total_announcements' AS metric, count(*)::text AS value FROM announcement
UNION ALL
SELECT 'status:' || source_status, count(*)::text FROM announcement GROUP BY source_status
UNION ALL
SELECT 'region:' || region, count(*)::text FROM announcement GROUP BY region
UNION ALL
SELECT 'housing_type:' || housing_type, count(*)::text FROM announcement GROUP BY housing_type
UNION ALL
SELECT 'recruitment:' || recruitment_type, count(*)::text FROM announcement GROUP BY recruitment_type
UNION ALL
SELECT 'total_models', count(*)::text FROM housing_model
UNION ALL
SELECT 'avg_models_per_notice', round((SELECT count(*)::numeric FROM housing_model) / (SELECT count(*) FROM announcement), 2)::text
UNION ALL
SELECT 'total_supplies', count(*)::text FROM announcement_supply
UNION ALL
SELECT 'total_model_supplies', count(*)::text FROM housing_model_supply
UNION ALL
SELECT 'total_schedules', count(*)::text FROM announcement_schedule
ORDER BY metric;
