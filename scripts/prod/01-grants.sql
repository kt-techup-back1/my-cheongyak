-- 운영 앱 계정(my_cheongyak_app) 권한 부여. 마이그레이션(소유자) 계정으로 마이그레이션을 적용한 뒤 실행합니다.
-- 비밀번호·접속 정보는 이 파일에 없습니다. 다시 실행해도 결과가 같습니다(멱등).
--   psql -X -v ON_ERROR_STOP=1 -f scripts/prod/01-grants.sql
--
-- 새 테이블을 만드는 마이그레이션은 아래 목록에 그 테이블과 앱에 필요한 DML을 함께 추가합니다.
-- 빠지거나 남는 이름이 있으면 이 스크립트가 중단되고, CI(DatabaseGrantScriptTest)도 실패합니다.
-- 목록의 비교 대상은 테이블 이름뿐입니다. 기존 테이블에 새 DELETE·UPDATE를 쓰게 되면 여기 권한도 직접 넓힙니다.
\set ON_ERROR_STOP on
BEGIN;

CREATE TEMP TABLE app_grant (table_name text PRIMARY KEY, privileges text NOT NULL) ON COMMIT DROP;
-- DELETE는 앱이 행을 직접 지우는 테이블에만 둡니다. 회원 탈퇴의 FK CASCADE는 자식 테이블의 DELETE 권한이 필요 없습니다.
-- SELECT ... FOR UPDATE·FOR SHARE와 ON CONFLICT DO UPDATE에는 UPDATE 권한이 필요합니다.
INSERT INTO app_grant VALUES
    ('announcement', 'SELECT, INSERT, UPDATE'),
    ('announcement_import_batch', 'SELECT, INSERT, UPDATE'),
    ('announcement_schedule', 'SELECT, INSERT, UPDATE, DELETE'),
    ('announcement_supply', 'SELECT, INSERT, UPDATE'),
    ('announcement_sync_request', 'SELECT, INSERT, UPDATE'),
    ('announcement_sync_stage', 'SELECT, INSERT, UPDATE'),
    ('correction_incident_outbox', 'SELECT, INSERT, UPDATE'),
    ('facility', 'SELECT, INSERT, UPDATE'),
    ('finance_policy', 'SELECT'),
    ('guest_draft', 'SELECT, INSERT, UPDATE, DELETE'),
    ('housing_model', 'SELECT, INSERT, UPDATE, DELETE'),
    ('housing_model_payment_schedule', 'SELECT, INSERT, UPDATE'),
    ('housing_model_supply', 'SELECT, INSERT, UPDATE, DELETE'),
    ('kakao_login_transaction', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member_external_account', 'SELECT, INSERT'),
    ('member_household_member', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member_interest', 'SELECT, INSERT, UPDATE'),
    ('member_one_time_token', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member_owned_home', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member_preference', 'SELECT, INSERT, UPDATE'),
    ('member_preferred_facility', 'SELECT, INSERT, DELETE'),
    ('member_preferred_housing_type', 'SELECT, INSERT, DELETE'),
    ('member_preferred_region', 'SELECT, INSERT, DELETE'),
    ('member_profile', 'SELECT, INSERT, UPDATE'),
    ('member_profile_spouse', 'SELECT, INSERT, UPDATE, DELETE'),
    ('member_session', 'SELECT, INSERT, UPDATE'),
    ('member_winning_record', 'SELECT, INSERT, UPDATE, DELETE'),
    ('notice_complex', 'SELECT, INSERT, UPDATE, DELETE'),
    ('notification', 'SELECT, INSERT, UPDATE'),
    ('notification_email_delivery', 'SELECT, INSERT, UPDATE'),
    ('notification_setting', 'SELECT, INSERT, UPDATE'),
    ('profile_draft_import', 'SELECT, INSERT'),
    -- 도보 경로 TTL 캐시(#190): 만료 행은 덮어씁니다.
    ('walking_route_cache', 'SELECT, INSERT, UPDATE');

DO $grants$
DECLARE
    unlisted text;
    unknown text;
    memberships text;
    g record;
BEGIN
    -- 0. 앱 계정은 소유자와 분리돼야 합니다. 관리 속성·다른 역할·객체 소유가 있으면 아래 권한 제한이 무력해집니다.
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'my_cheongyak_app') THEN
        RAISE EXCEPTION '없는 역할: my_cheongyak_app';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'my_cheongyak_app'
                   AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)) THEN
        RAISE EXCEPTION 'my_cheongyak_app에 관리 권한 속성이 있습니다.';
    END IF;
    SELECT string_agg(pg_get_userbyid(roleid), ', ') INTO memberships
    FROM pg_auth_members WHERE pg_get_userbyid(member) = 'my_cheongyak_app';
    IF memberships IS NOT NULL THEN
        RAISE EXCEPTION 'my_cheongyak_app이 다른 역할에 가입돼 있습니다: %', memberships;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_class
               WHERE relnamespace = 'public'::regnamespace AND pg_get_userbyid(relowner) = 'my_cheongyak_app') THEN
        RAISE EXCEPTION 'my_cheongyak_app이 public 객체의 소유자입니다. 마이그레이션 계정과 분리하세요.';
    END IF;

    -- 1. 목록과 실제 테이블이 같은지 확인합니다. 다르면 아무것도 바꾸지 않습니다.
    SELECT string_agg(tablename, ', ' ORDER BY tablename) INTO unlisted
    FROM pg_tables
    WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'
      AND tablename NOT IN (SELECT table_name FROM app_grant);
    SELECT string_agg(table_name, ', ' ORDER BY table_name) INTO unknown
    FROM app_grant
    WHERE table_name NOT IN (SELECT tablename FROM pg_tables WHERE schemaname = 'public');
    IF unlisted IS NOT NULL OR unknown IS NOT NULL THEN
        RAISE EXCEPTION E'운영 권한 목록(scripts/prod/01-grants.sql)과 DB 테이블이 다릅니다.\n  목록에 없는 테이블: %\n  DB에 없는 테이블: %',
            coalesce(unlisted, '없음'), coalesce(unknown, '없음');
    END IF;

    -- 2. 모두 회수한 뒤 목록대로만 부여합니다. 새 테이블에 자동 부여(기본 권한)는 쓰지 않습니다.
    REVOKE CREATE ON SCHEMA public FROM my_cheongyak_app;
    GRANT USAGE ON SCHEMA public TO my_cheongyak_app;
    REVOKE ALL ON ALL TABLES IN SCHEMA public FROM my_cheongyak_app;
    REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM my_cheongyak_app;
    ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM my_cheongyak_app;
    FOR g IN SELECT * FROM app_grant LOOP
        EXECUTE format('GRANT %s ON TABLE public.%I TO my_cheongyak_app', g.privileges, g.table_name);
    END LOOP;
    IF has_schema_privilege('my_cheongyak_app', 'public', 'CREATE') THEN
        RAISE EXCEPTION 'my_cheongyak_app에 public 스키마 CREATE 권한이 남아 있습니다(PUBLIC에 준 권한 확인).';
    END IF;
END
$grants$;

COMMIT;
