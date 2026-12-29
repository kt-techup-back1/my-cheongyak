-- 표준 CSV(scripts/facility/convert.py의 출력)를 facility에 적재합니다. 출처와 운영 절차는 docs/FACILITY_DATA.md에 있습니다.
-- 테이블 소유자 계정으로 실행합니다(앱 계정에는 facility DELETE 권한이 없습니다). CSV는 표준 입력으로 받습니다.
--   psql -X -v ON_ERROR_STOP=1 -f load.sql < facilities.csv
--
-- 한 트랜잭션이라 중간에 실패하면 기존 행이 그대로 남습니다. 같은 CSV를 다시 넣어도 행이 늘거나 바뀌지 않습니다.
-- CSV에 들어 있는 원본(source)만 바꿉니다. 키가 CSV에서 사라진 시설만 도보 캐시와 함께 지웁니다.
-- 사라진 행이 원본·카테고리별로 10%를 넘으면 중단합니다. 의도한 변경이면 -v allow_shrink=1을 붙입니다.
\set ON_ERROR_STOP on
\if :{?allow_shrink}
\else
  \set allow_shrink 0
\endif
\if :{?lock_timeout}
\else
  \set lock_timeout 10s
\endif
BEGIN;
SELECT set_config('lock_timeout', :'lock_timeout', true),
       set_config('facility_load.allow_shrink', :'allow_shrink', true) \g /dev/null

-- 적재는 한 번에 하나만 실행합니다. 조회는 막지 않으며, 다른 적재가 끝나지 않으면 시간 초과로 실패합니다.
LOCK TABLE facility IN SHARE ROW EXCLUSIVE MODE;

CREATE TEMP TABLE facility_raw (
    source text, source_key text, category text, region text, name text,
    latitude text, longitude text, fetched_at timestamptz
) ON COMMIT DROP;
\copy facility_raw FROM pstdin WITH (FORMAT csv, HEADER match)

DO $input$
BEGIN
    IF EXISTS (SELECT 1 FROM facility_raw WHERE source = 'data.go.kr/15012890')
       AND (EXISTS (SELECT 1 FROM facility WHERE source = 'data.go.kr/15012890' AND source_key LIKE '%#%')
            OR EXISTS (SELECT 1 FROM facility_raw WHERE source = 'data.go.kr/15012890' AND source_key LIKE '%#%')) THEN
        RAISE WARNING '이전 방식의 공원 키가 있습니다. 공원만 보류합니다. 변환을 다시 실행하고 기존 키는 대조해 주세요.';
        DELETE FROM facility_raw WHERE source = 'data.go.kr/15012890';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM facility_raw) THEN
        RAISE EXCEPTION '적재할 입력 행이 없습니다. 아무것도 바꾸지 않았습니다.';
    END IF;
    IF EXISTS (SELECT 1 FROM facility_raw
               WHERE coalesce(source, '') !~ '[^[:space:]]' OR coalesce(source_key, '') !~ '[^[:space:]]') THEN
        RAISE EXCEPTION '원본 식별자가 비어 있습니다. 아무것도 바꾸지 않았습니다.';
    END IF;
END
$input$;
ANALYZE facility_raw;

-- 제외 사유는 하나만 붙입니다. 좌표가 같은 시설은 합치지 않고, 같은 키가 되풀이될 때만 한 행을 남깁니다.
-- 범위는 서울·경기를 넉넉히 감싼 사각형입니다. 경기도 광주시로 잘못 적힌 광주광역시 좌표 같은 오류를 거릅니다.
CREATE TEMP TABLE facility_checked ON COMMIT DROP AS
WITH parsed AS (
    SELECT source, source_key, category, region, name, fetched_at,
           CASE WHEN latitude ~ '^\d{1,3}(\.\d+)?$' THEN round(latitude::numeric, 6) END AS latitude,
           CASE WHEN longitude ~ '^\d{1,3}(\.\d+)?$' THEN round(longitude::numeric, 6) END AS longitude
    FROM facility_raw
), judged AS (
    SELECT *, CASE
        WHEN region IS NULL OR region NOT IN ('서울', '경기') THEN '서울·경기 밖'
        WHEN coalesce(name, '') !~ '[^[:space:]]' THEN '이름 없음'
        WHEN latitude IS NULL OR longitude IS NULL THEN '좌표 없음'
        WHEN latitude NOT BETWEEN 36.85 AND 38.35 OR longitude NOT BETWEEN 126.3 AND 127.9 THEN '범위 밖 좌표'
    END AS problem
    FROM parsed
)
SELECT source, source_key, category, region, name, latitude, longitude, fetched_at,
       CASE WHEN problem IS NULL AND row_number() OVER (
                PARTITION BY source, source_key, problem ORDER BY name, latitude, longitude) > 1
            THEN '같은 키 중복' ELSE problem END AS problem
FROM judged;

CREATE TEMP TABLE facility_new ON COMMIT DROP AS
SELECT source, source_key, category, region, name, latitude, longitude, fetched_at
FROM facility_checked WHERE problem IS NULL;
CREATE UNIQUE INDEX ON facility_new (source, source_key);
ANALYZE facility_new;

\echo '제외한 행 (원본 | 사유 | 건수)'
SELECT source, problem, count(*) FROM facility_checked WHERE problem IS NOT NULL GROUP BY 1, 2 ORDER BY 1, 2;
\echo '적재할 행 (카테고리 | 서울 | 경기)'
SELECT category, count(*) FILTER (WHERE region = '서울') AS seoul, count(*) FILTER (WHERE region = '경기') AS gyeonggi
FROM facility_new GROUP BY 1 ORDER BY 1;

CREATE TEMP TABLE facility_gone ON COMMIT DROP AS
SELECT f.id, f.source, f.category FROM facility f
WHERE f.source IN (SELECT source FROM facility_raw)
  AND NOT EXISTS (SELECT 1 FROM facility_raw r WHERE r.source = f.source AND r.source_key = f.source_key);

DO $check$
DECLARE
    blocked text;
BEGIN
    -- 한 지역이 빠지면 경계 근처 단지에서 더 가까운 시설이 없는 것처럼 보여 미충족으로 잘못 판정합니다.
    SELECT string_agg(format('%s 서울 %s건·경기 %s건', category, seoul, gyeonggi), ', ') INTO blocked
    FROM (SELECT category, count(*) FILTER (WHERE problem IS NULL AND region = '서울') AS seoul,
                 count(*) FILTER (WHERE problem IS NULL AND region = '경기') AS gyeonggi
          FROM facility_checked GROUP BY category) AS by_region
    WHERE seoul = 0 OR gyeonggi = 0;
    IF blocked IS NOT NULL THEN
        RAISE EXCEPTION '한 지역이 0건인 카테고리가 있습니다: %. 아무것도 바꾸지 않았습니다.', blocked;
    END IF;
    SELECT string_agg(format('%s %s %s건 중 %s건', source, category, total, gone), ', ') INTO blocked
    FROM (SELECT f.source, f.category, count(*) AS total, count(g.id) AS gone
          FROM facility f LEFT JOIN facility_gone g ON g.id = f.id
          GROUP BY f.source, f.category) AS shrink
    WHERE gone * 10 > total;
    IF blocked IS NOT NULL AND current_setting('facility_load.allow_shrink') <> '1' THEN
        RAISE EXCEPTION '기존 시설이 10%% 넘게 사라집니다: %. 원본을 확인하고, 의도한 변경이면 -v allow_shrink=1로 다시 실행하세요.', blocked;
    END IF;
END
$check$;

\echo '기존 행과 비교 (새 시설 | 이름·좌표·카테고리 변경 | 삭제)'
SELECT count(*) FILTER (WHERE f.id IS NULL) AS added,
       count(*) FILTER (WHERE (f.category, f.name, f.latitude, f.longitude)
                           <> (n.category, n.name, n.latitude, n.longitude)) AS changed,
       (SELECT count(*) FROM facility_gone) AS removed
FROM facility_new n LEFT JOIN facility f USING (source, source_key);

DELETE FROM walking_route_cache WHERE facility_id IN (SELECT id FROM facility_gone);
DELETE FROM facility WHERE id IN (SELECT id FROM facility_gone);

-- id는 유지합니다. 도보 캐시는 저장 당시 좌표가 지금과 같을 때만 쓰이므로 좌표가 바뀌어도 지우지 않습니다.
INSERT INTO facility AS f (source, source_key, category, name, latitude, longitude, fetched_at)
SELECT source, source_key, category, name, latitude, longitude, fetched_at
FROM facility_new ORDER BY category, latitude, longitude
ON CONFLICT (source, source_key) DO UPDATE SET
    category = excluded.category, name = excluded.name, latitude = excluded.latitude,
    longitude = excluded.longitude, fetched_at = excluded.fetched_at
WHERE (f.category, f.name, f.latitude, f.longitude, f.fetched_at) IS DISTINCT FROM
      (excluded.category, excluded.name, excluded.latitude, excluded.longitude, excluded.fetched_at);
COMMIT;
ANALYZE facility;
