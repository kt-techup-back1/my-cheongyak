-- 내 PC(local 프로필) 전용 가상 표본 59건. 실제 공고가 아닙니다. 서버 시작 때 SampleDataLoader가 실행합니다.
--   9001~9009: 특수 사례(아래 VALUES 한 줄이 한 사례)
--   9010~9059: 지역·접수 상태·주택 구분·공급 유형·주택형 수의 조합(난수 없음)
-- 접수 상태 phase: 0=예정, 1=접수 중, 2=마감. 날짜는 처음 넣은 날(KST) 기준이며 이후에는 갱신하지 않습니다.
-- 같은 ID나 원천 키가 있으면 건너뛰므로, 팀원이 바꾼 값을 덮어쓰지 않습니다. 처음 상태가 필요하면 DB를 다시 만듭니다.
DO $samples$
DECLARE
    today date := (now() AT TIME ZONE 'Asia/Seoul')::date;
    s record;
    complex bigint;
    general bigint;
    newlywed bigint;
    first_time bigint;
    model bigint;
    region_name text;
    published date;
    receipt_from date;
    receipt_to date;
    special_units integer;
    incomplete boolean;
BEGIN
    FOR s IN
        SELECT * FROM (VALUES
            (9001, '서울 접수 중 · 일반+특별',    'SEOUL',    1, 'PRIVATE',  true,  2, 'ACTIVE',              'NORMAL'),
            (9002, '경기 접수 중 · 특별공급 0세대', 'GYEONGGI', 1, 'PRIVATE',  true,  1, 'ACTIVE',              'ZERO_SPECIAL'),
            (9003, '경기 접수 예정',              'GYEONGGI', 0, 'PRIVATE',  true,  2, 'ACTIVE',              'NORMAL'),
            (9004, '서울 국민주택(공공분양)',      'SEOUL',    1, 'NATIONAL', true,  2, 'ACTIVE',              'NORMAL'),
            (9005, '경기 일정·가격 일부 없음',     'GYEONGGI', 1, 'UNKNOWN',  true,  1, 'ACTIVE',              'INCOMPLETE'),
            (9006, '서울 공고일 없음',            'SEOUL',    1, 'PRIVATE',  false, 1, 'ACTIVE',              'NO_NOTICE_DATE'),
            (9007, '경기 9001과 같은 공고일',      'GYEONGGI', 1, 'PRIVATE',  false, 1, 'ACTIVE',              'NORMAL'),
            (9008, '서울 원천 미확인',            'SEOUL',    2, 'PRIVATE',  false, 1, 'MISSING_UNCONFIRMED', 'NORMAL'),
            (9009, '경기 공식 취소',              'GYEONGGI', 1, 'PRIVATE',  false, 1, 'CANCELED_CONFIRMED',  'NORMAL')
        ) AS fixed (id, label, region, phase, classification, special, model_count, status, variant)
        UNION ALL
        SELECT 9010 + i,
            format('%s %s %s %s %s',
                (ARRAY['서울', '경기'])[1 + i % 2],
                (ARRAY['접수 예정', '접수 중', '접수 마감'])[1 + i % 3],
                (ARRAY['민영', '국민'])[1 + (i / 6) % 2],
                (ARRAY['일반공급', '일반+특별'])[1 + (i / 12) % 2],
                9010 + i),
            (ARRAY['SEOUL', 'GYEONGGI'])[1 + i % 2],
            i % 3,
            (ARRAY['PRIVATE', 'NATIONAL'])[1 + (i / 6) % 2],
            (i / 12) % 2 = 1,
            1 + (i / 7) % 4,
            'ACTIVE',
            'NORMAL'
        FROM generate_series(0, 49) AS i
        ORDER BY 1
    LOOP
        incomplete := s.variant = 'INCOMPLETE';
        region_name := CASE s.region WHEN 'SEOUL' THEN '서울특별시' ELSE '경기도' END;
        -- 9001·9007은 같은 공고일(목록의 ID 정렬 확인용). 조합 사례도 5일 주기로 날짜가 겹칩니다.
        published := today - (ARRAY[3, 14, 45])[1 + s.phase]
            - CASE WHEN s.id < 9010 THEN 0 ELSE s.id % 5 END;
        -- 접수 기간은 실제보다 길게 잡아, DB를 만든 뒤 한동안 "예정·접수 중"이 유지되게 합니다.
        receipt_from := today + (ARRAY[30, -1, -25])[1 + s.phase];
        receipt_to := today + (ARRAY[33, 30, -22])[1 + s.phase];

        INSERT INTO announcement (id, source, house_manage_no, notice_no, title, region, notice_date, official_url,
            source_address, source_status, cancellation_evidence, revision, notice_fingerprint, updated_at,
            last_seen_at, missing_fields, housing_classification)
        VALUES (s.id, 'SAMPLE', 'SAMPLE-' || s.id, 'SAMPLE-' || s.id, '[샘플] ' || s.label, s.region,
            CASE WHEN s.variant <> 'NO_NOTICE_DATE' THEN published END,
            CASE WHEN NOT incomplete THEN 'https://example.org/samples/' || s.id END,
            CASE WHEN NOT incomplete THEN region_name || ' 샘플구 가상로 ' || (s.id - 9000) END,
            s.status,
            CASE WHEN s.status = 'CANCELED_CONFIRMED' THEN jsonb_build_object(
                'key', jsonb_build_object('houseManageNo', 'SAMPLE-' || s.id, 'noticeNo', 'SAMPLE-' || s.id),
                'officialUrl', 'https://example.org/samples/' || s.id || '/cancellation',
                'publishedOn', to_char(today - 1, 'YYYY-MM-DD'),
                'verifiedAt', to_char(today - 1, 'YYYY-MM-DD') || 'T00:00:00Z',
                'entireNotice', true) END,
            1, 'sample:' || s.id, now(), now(),
            CASE
                WHEN incomplete THEN '[{"field":"noticeAddress","cause":"SOURCE_EMPTY"}]'::jsonb
                ELSE '[]'::jsonb
            END,
            s.classification)
        ON CONFLICT DO NOTHING;
        CONTINUE WHEN NOT FOUND;

        -- 누락 사례의 주택형은 단지에 연결하지 않습니다(unassignedHousingModels 확인용).
        complex := NULL;
        IF NOT incomplete THEN
            INSERT INTO notice_complex (announcement_id, complex_key, association_status, name, address)
            VALUES (s.id, 'SAMPLE-' || s.id, 'NOTICE_GROUP', '[샘플] 가상단지 ' || s.id, region_name || ' 샘플구')
            RETURNING id INTO complex;
        END IF;

        INSERT INTO announcement_supply (announcement_id, type) VALUES (s.id, 'GENERAL') RETURNING id INTO general;
        IF s.special THEN
            INSERT INTO announcement_supply (announcement_id, type)
            VALUES (s.id, 'NEWLYWED') RETURNING id INTO newlywed;
            INSERT INTO announcement_supply (announcement_id, type)
            VALUES (s.id, 'FIRST_TIME_BUYER') RETURNING id INTO first_time;
        END IF;

        special_units := CASE WHEN s.special AND s.variant <> 'ZERO_SPECIAL' THEN 3 ELSE 0 END;
        FOR m IN 1..s.model_count LOOP
            INSERT INTO housing_model (announcement_id, notice_complex_id, model_key, model_no, name,
                exclusive_area_m2, top_price_won, special_household_total, source_supply_counts)
            VALUES (s.id, complex, '0' || m, '0' || m, (ARRAY['059A', '074A', '084A', '101A'])[m],
                CASE WHEN NOT incomplete THEN (ARRAY[59.99, 74.95, 84.98, 101.97])[m] END,
                CASE WHEN NOT incomplete THEN 300000000 + m * 200000000 END,
                CASE WHEN NOT incomplete THEN special_units * 2 END,
                '{}'::jsonb)
            RETURNING id INTO model;

            INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
            VALUES (s.id, model, general,
                CASE WHEN NOT incomplete THEN 10 * m END,
                CASE WHEN incomplete THEN 'SOURCE_EMPTY' ELSE 'CONFIRMED' END);
            IF s.special THEN
                INSERT INTO housing_model_supply (announcement_id, housing_model_id, supply_id, household_count, status)
                SELECT s.id, model, supply,
                    CASE WHEN NOT incomplete THEN special_units END,
                    CASE WHEN incomplete THEN 'UNVERIFIED_MAPPING' ELSE 'CONFIRMED' END
                FROM unnest(ARRAY[newlywed, first_time]) AS supply;
            END IF;
        END LOOP;

        CONTINUE WHEN incomplete;
        INSERT INTO announcement_schedule (announcement_id, event_key, type, supply_id, area, starts_on, ends_on)
        VALUES
            (s.id, 'RECEIPT:ALL', 'RECEIPT', NULL, NULL, receipt_from, receipt_to),
            (s.id, 'PRIORITY_1_RECEIPT:LOCAL', 'PRIORITY_1_RECEIPT', general, 'LOCAL', receipt_from, receipt_from),
            (s.id, 'WINNER:ALL', 'WINNER', NULL, NULL, receipt_to + 7, receipt_to + 7),
            (s.id, 'CONTRACT:ALL', 'CONTRACT', NULL, NULL, receipt_to + 19, receipt_to + 21);
        IF s.special THEN
            INSERT INTO announcement_schedule (announcement_id, event_key, type, starts_on, ends_on)
            VALUES (s.id, 'SPECIAL_RECEIPT:ALL', 'SPECIAL_RECEIPT', receipt_from, receipt_from);
        END IF;
    END LOOP;

    -- ID를 직접 지정했으므로, 이후 수집이 같은 번호를 다시 받지 않게 시퀀스를 올립니다.
    PERFORM setval('announcement_id_seq', greatest((SELECT max(id) FROM announcement),
        (SELECT last_value FROM announcement_id_seq)));
END
$samples$;
