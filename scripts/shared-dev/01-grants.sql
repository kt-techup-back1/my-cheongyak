-- shared-dev 개발 계정 권한 정리(관리자 계정 postgres로 실행). 비밀번호·접속 정보는 이 파일에 없습니다.
-- 다시 실행해도 같은 결과가 되도록(멱등) 작성했습니다. 새 테이블을 만드는 마이그레이션을 적용한 뒤에도 실행합니다.
--   psql -X -v ON_ERROR_STOP=1 -f scripts/shared-dev/01-grants.sql
\set ON_ERROR_STOP on
BEGIN;

-- 0. 전제: 그룹 역할(my_cheongyak_dev)과 개인 계정 5개가 먼저 있어야 합니다. 없으면 여기서 중단합니다.
DO $check$
DECLARE missing text;
BEGIN
    SELECT string_agg(r, ', ') INTO missing
    FROM unnest(ARRAY['my_cheongyak_dev', 'mc_dongyun', 'mc_hanuk', 'mc_minseung', 'mc_sangmin', 'mc_younghun']) AS r
    WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION '없는 역할: %', missing;
    END IF;
END
$check$;

-- 1. 스키마: 개발 계정은 객체를 만들 수 없고(CREATE 없음) 이름 조회(USAGE)만 합니다.
REVOKE CREATE ON SCHEMA public FROM mc_dongyun, mc_hanuk, mc_minseung, mc_sangmin, mc_younghun, my_cheongyak_dev;
GRANT USAGE ON SCHEMA public TO my_cheongyak_dev;

-- 2. 테이블: 먼저 모두 걷어낸 뒤 앱이 쓰는 테이블에만 DML을 줍니다(TRUNCATE·REFERENCES·TRIGGER 제외).
--    flyway_schema_history는 목록에 없으므로 개발 계정이 읽을 수 없습니다.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM my_cheongyak_dev;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
    announcement, announcement_import_batch, announcement_schedule, announcement_supply,
    guest_draft, housing_model, housing_model_supply, notice_complex
    TO my_cheongyak_dev;

-- 3. 시퀀스: 이 프로젝트는 IDENTITY 컬럼만 쓰므로 시퀀스 권한을 따로 주지 않습니다(INSERT가 내부에서 처리).
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM my_cheongyak_dev;

-- 4. 앞으로 postgres가 public에 만드는 테이블은 같은 DML 권한을 자동으로 받습니다.
--    Supabase 기본 권한(anon·authenticated·service_role)은 이미 제거되어 있으며 02-verify-admin.sql이 확인합니다.
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO my_cheongyak_dev;

-- 5. Supabase 공개 역할(anon·authenticated·service_role)은 public의 객체에 권한이 없어야 합니다(Data API 노출 방지).
--    현재 shared-dev는 이미 이 상태이며, 다른 환경이나 이후 변경에서 되돌아가지 않게 같이 고정합니다.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, authenticated, service_role;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public REVOKE ALL ON TABLES FROM anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public REVOKE ALL ON SEQUENCES FROM anon, authenticated, service_role;

-- 6. 개인 계정 한도: 멈춘 트랜잭션이 잠금을 쥐고 있지 않게 하고, 풀러 연결 소진을 막습니다.
DO $limits$
DECLARE r text;
BEGIN
    FOREACH r IN ARRAY ARRAY['mc_dongyun', 'mc_hanuk', 'mc_minseung', 'mc_sangmin', 'mc_younghun'] LOOP
        EXECUTE format('ALTER ROLE %I CONNECTION LIMIT 5', r);
        EXECUTE format('ALTER ROLE %I SET idle_in_transaction_session_timeout = %L', r, '60s');
    END LOOP;
END
$limits$;

COMMIT;
