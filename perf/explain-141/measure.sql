-- #141 공고 목록 실행 계획 측정. run.sh가 마이그레이션과 합성 데이터를 적재한 임시 DB에서만 실행합니다.
-- 인덱스 구성을 바꿔 가며 재므로 공용·운영 DB에서 실행하지 않습니다.
\set ON_ERROR_STOP on
SET client_min_messages = warning;

-- AnnouncementRepository의 VISIBLE_NOTICES·countVisible·findVisiblePage와 같은 SQL입니다.
PREPARE count_visible(text) AS
    SELECT count(*) FROM announcement
    WHERE source_status <> 'CANCELED_CONFIRMED' AND superseded_by_announcement_id IS NULL
      AND (CAST($1 AS text) IS NULL OR region = $1);
PREPARE visible_page(text, int, bigint) AS
    SELECT * FROM announcement
    WHERE source_status <> 'CANCELED_CONFIRMED' AND superseded_by_announcement_id IS NULL
      AND (CAST($1 AS text) IS NULL OR region = $1)
    ORDER BY notice_date DESC NULLS LAST, id DESC
    LIMIT $2 OFFSET $3;

CREATE TEMP TABLE sample (
    config text, mode text, query text, execution_ms numeric, buffers bigint, plan text);

-- 계획 트리에서 노드 종류와 사용한 인덱스·정렬 방식을 위에서 아래로 모읍니다.
CREATE FUNCTION pg_temp.shape(node jsonb) RETURNS text LANGUAGE sql AS $$
    SELECT concat_ws(' > ',
        (node->>'Node Type')
            || coalesce(' [' || (node->>'Index Name') || ']', '')
            || coalesce(' (' || (node->>'Sort Method') || ')', ''),
        (SELECT string_agg(pg_temp.shape(child), ' + ') FROM jsonb_array_elements(node->'Plans') child))
$$;

CREATE FUNCTION pg_temp.measure(config text, runs int) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
    mode text;
    query record;
    result json;
    plan jsonb;
BEGIN
    FOREACH mode IN ARRAY ARRAY['force_custom_plan', 'force_generic_plan'] LOOP
        PERFORM set_config('plan_cache_mode', mode, false);
        FOR query IN
            WITH totals AS (
                SELECT count(*) AS all_rows, count(*) FILTER (WHERE region = 'SEOUL') AS seoul_rows
                FROM announcement
                WHERE source_status <> 'CANCELED_CONFIRMED' AND superseded_by_announcement_id IS NULL)
            SELECT q.name, q.statement FROM totals, LATERAL (VALUES
                ('1 count all', 'count_visible(NULL)'),
                ('2 count seoul', $q$count_visible('SEOUL')$q$),
                ('3 first all', 'visible_page(NULL, 20, 0)'),
                ('4 first seoul', $q$visible_page('SEOUL', 20, 0)$q$),
                ('5 deep all', format('visible_page(NULL, 20, %s)', all_rows * 7 / 10)),
                ('6 deep seoul', format('visible_page(%L, 20, %s)', 'SEOUL', seoul_rows * 7 / 10))
            ) AS q(name, statement)
        LOOP
            FOR run IN 0..runs LOOP
                EXECUTE 'EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) EXECUTE ' || query.statement INTO result;
                plan := result::jsonb->0;
                CONTINUE WHEN run = 0; -- 첫 실행은 캐시 준비용이라 버립니다.
                INSERT INTO sample VALUES (config, mode, query.name, (plan->>'Execution Time')::numeric,
                    (plan->'Plan'->>'Shared Hit Blocks')::bigint + (plan->'Plan'->>'Shared Read Blocks')::bigint,
                    pg_temp.shape(plan->'Plan'));
            END LOOP;
        END LOOP;
    END LOOP;
END $$;

-- 비교할 인덱스 구성. current는 V3 + V9 그대로입니다.
CREATE FUNCTION pg_temp.use_config(config text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    DROP INDEX IF EXISTS announcement_latest_region_idx, announcement_latest_visible_idx,
        x141_latest, x141_region_latest, x141_region_visible;
    IF config IN ('v3_only', 'current', 'current_plus_region_visible') THEN
        CREATE INDEX announcement_latest_region_idx ON announcement (region, notice_date DESC NULLS LAST, id DESC)
            WHERE superseded_by_announcement_id IS NULL;
    END IF;
    IF config IN ('current', 'current_plus_region_visible') THEN
        CREATE INDEX announcement_latest_visible_idx ON announcement (notice_date DESC NULLS LAST, id DESC)
            WHERE superseded_by_announcement_id IS NULL AND source_status <> 'CANCELED_CONFIRMED';
    END IF;
    IF config = 'erd_candidates' THEN -- ERD 4절에 적힌 정렬 인덱스 후보를 조건 없이 만든 구성
        CREATE INDEX x141_latest ON announcement (notice_date DESC NULLS LAST, id DESC);
        CREATE INDEX x141_region_latest ON announcement (region, notice_date DESC NULLS LAST, id DESC);
    END IF;
    IF config = 'current_plus_region_visible' THEN -- 지역 인덱스의 조건을 공개 목록과 맞춘 추가 후보
        CREATE INDEX x141_region_visible ON announcement (region, notice_date DESC NULLS LAST, id DESC)
            WHERE superseded_by_announcement_id IS NULL AND source_status <> 'CANCELED_CONFIRMED';
    END IF;
END $$;

\o /dev/null
-- 구성을 번갈아 3회 반복해 특정 시간대의 흔들림이 한 구성에 몰리지 않게 합니다.
SELECT format('SELECT pg_temp.use_config(%L)', c), 'VACUUM (ANALYZE) announcement',
       format('SELECT pg_temp.measure(%L, 5)', c)
FROM generate_series(1, 3) AS round,
     unnest(ARRAY['none', 'v3_only', 'current', 'erd_candidates', 'current_plus_region_visible'])
         WITH ORDINALITY AS t(c, n)
ORDER BY round, n
\gexec
\o

\pset footer off
\echo
\echo '### 데이터 분포'
SELECT region, source_status, count(*) FROM announcement GROUP BY 1, 2 ORDER BY 1, 2;
\echo '### 실행 시간 중앙값(ms, 15회)'
SELECT mode, query,
    round(percentile_cont(0.5) WITHIN GROUP (ORDER BY execution_ms) FILTER (WHERE config = 'none')::numeric, 3) AS none,
    round(percentile_cont(0.5) WITHIN GROUP (ORDER BY execution_ms) FILTER (WHERE config = 'v3_only')::numeric, 3) AS v3_only,
    round(percentile_cont(0.5) WITHIN GROUP (ORDER BY execution_ms) FILTER (WHERE config = 'current')::numeric, 3) AS current,
    round(percentile_cont(0.5) WITHIN GROUP (ORDER BY execution_ms) FILTER (WHERE config = 'erd_candidates')::numeric, 3) AS erd_candidates,
    round(percentile_cont(0.5) WITHIN GROUP (ORDER BY execution_ms) FILTER (WHERE config = 'current_plus_region_visible')::numeric, 3) AS plus_region_visible
FROM sample GROUP BY mode, query ORDER BY mode, query;
\echo '### 읽은 버퍼(8kB 블록)와 실행 계획'
SELECT config, mode, query, max(buffers) AS buffers, string_agg(DISTINCT plan, ' | ') AS plan
FROM sample GROUP BY config, mode, query
ORDER BY array_position(ARRAY['none', 'v3_only', 'current', 'erd_candidates', 'current_plus_region_visible'], config),
         mode, query;

-- 인덱스 크기는 세 후보를 모두 만든 상태에서 봅니다.
\o /dev/null
SELECT pg_temp.use_config('current_plus_region_visible');
\o
CREATE INDEX x141_latest ON announcement (notice_date DESC NULLS LAST, id DESC);
CREATE INDEX x141_region_latest ON announcement (region, notice_date DESC NULLS LAST, id DESC);
\echo '### 인덱스·테이블 크기'
SELECT relname, pg_size_pretty(pg_relation_size(oid)) AS size FROM pg_class
WHERE relname IN ('announcement', 'announcement_latest_region_idx', 'announcement_latest_visible_idx',
                  'x141_latest', 'x141_region_latest', 'x141_region_visible')
ORDER BY relname;
