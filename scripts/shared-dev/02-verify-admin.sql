-- 관리자 계정으로 실행하는 권한 점검입니다. 읽기 전용 트랜잭션이라 아무것도 바꾸지 않습니다.
-- 하나라도 어긋나면 어긋난 항목을 나열하고 오류로 끝납니다.
--   psql -X -v ON_ERROR_STOP=1 -f scripts/shared-dev/02-verify-admin.sql
\set ON_ERROR_STOP on
BEGIN READ ONLY;

DO $verify$
DECLARE
    total int;
    fails text[];
BEGIN
    WITH
    app_tables(t) AS (
        VALUES ('announcement'), ('announcement_import_batch'), ('announcement_schedule'), ('announcement_supply'),
               ('guest_draft'), ('housing_model'), ('housing_model_supply'), ('notice_complex')
    ),
    devs(r) AS (
        VALUES ('mc_dongyun'), ('mc_hanuk'), ('mc_minseung'), ('mc_sangmin'), ('mc_younghun')
    ),
    -- 권한은 그룹 역할뿐 아니라 개인 계정별로 확인합니다(개인 계정에 직접 준 권한·다른 역할 상속도 잡기 위해).
    -- 존재하지 않는 역할은 has_table_privilege가 오류를 내므로 제외하고, 없는 계정은 아래 '계정 존재' 항목이 알립니다.
    subjects(r) AS (
        SELECT rolname::text FROM pg_roles WHERE rolname = 'my_cheongyak_dev' OR rolname IN (SELECT r FROM devs)
    ),
    chk(name, ok) AS (
        -- 앱 테이블 8개: DML 4종은 허용, 그 밖의 권한은 없어야 합니다.
        SELECT format('%s %s on %s (%s)', CASE WHEN want THEN '허용' ELSE '거부' END, p, t, s.r),
               has_table_privilege(s.r, 'public.' || t, p) = want
        FROM app_tables
        CROSS JOIN subjects s
        CROSS JOIN (VALUES ('SELECT', true), ('INSERT', true), ('UPDATE', true), ('DELETE', true),
                           ('TRUNCATE', false), ('REFERENCES', false), ('TRIGGER', false)) AS v(p, want)
        UNION ALL
        -- 마이그레이션 이력 테이블은 개발 계정이 접근할 수 없어야 합니다.
        SELECT '거부 SELECT on flyway_schema_history (' || s.r || ')',
               NOT has_table_privilege(s.r, 'public.flyway_schema_history', 'SELECT')
        FROM subjects s
        UNION ALL
        -- 위 목록에 없는 public 테이블(새 마이그레이션이 만든 것)은 기본 권한으로 DML을 받습니다. 01-grants.sql 목록 갱신 대상입니다.
        SELECT '01-grants.sql 목록에 없는 테이블: ' || c.relname, false
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND c.relname <> 'flyway_schema_history'
          AND c.relname NOT IN (SELECT t FROM app_tables)
        UNION ALL
        -- IDENTITY가 아닌 시퀀스는 개발 계정에 권한이 없어 INSERT가 실패합니다. 있으면 알립니다.
        SELECT '일반 시퀀스(권한 부여 필요): ' || c.relname, false
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND c.relkind = 'S'
          AND NOT EXISTS (SELECT 1 FROM pg_depend d
                          WHERE d.objid = c.oid AND d.classid = 'pg_class'::regclass AND d.deptype = 'i')
        UNION ALL
        -- 개인 계정 5개: 권한 속성, 스키마 CREATE, 그룹 가입 방식, 접속 한도.
        SELECT r || ' 계정 존재 + 관리 권한 속성 없음(super·createdb·createrole·replication·bypassrls)',
               coalesce((SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
                         FROM pg_roles WHERE rolname = r), false)
        FROM devs
        UNION ALL
        SELECT r || ' public 스키마 CREATE 없음', NOT has_schema_privilege(r, 'public', 'CREATE')
        FROM devs
        UNION ALL
        SELECT r || ' 그룹 가입(권한 상속 O, SET ROLE X)',
               EXISTS (SELECT 1 FROM pg_auth_members m
                       WHERE pg_get_userbyid(m.roleid) = 'my_cheongyak_dev' AND pg_get_userbyid(m.member) = r
                         AND m.inherit_option AND NOT m.set_option)
        FROM devs
        UNION ALL
        -- 그룹 말고 다른 역할(예: pg_write_all_data)을 상속하면 위 권한 점검 밖의 권한이 생깁니다.
        SELECT r || ' my_cheongyak_dev 외에 가입한 역할 없음',
               NOT EXISTS (SELECT 1 FROM pg_auth_members m
                           WHERE pg_get_userbyid(m.member) = r AND pg_get_userbyid(m.roleid) <> 'my_cheongyak_dev')
        FROM devs
        UNION ALL
        SELECT r || ' 접속 한도 5', coalesce((SELECT rolconnlimit FROM pg_roles WHERE rolname = r), 0) = 5
        FROM devs
        UNION ALL
        -- Supabase 공개 역할은 public의 어떤 테이블·시퀀스도 쓸 수 없어야 합니다(Data API 노출 방지).
        SELECT 'public 객체에 ' || g || ' 권한 없음: ' || c.relname, false
        FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
        CROSS JOIN (VALUES ('anon'), ('authenticated'), ('service_role')) AS gr(g)
        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p', 'S')
          AND EXISTS (SELECT 1
                      FROM aclexplode(coalesce(c.relacl,
                                               acldefault((CASE WHEN c.relkind = 'S' THEN 's' ELSE 'r' END)::"char", c.relowner))) a
                      WHERE pg_get_userbyid(a.grantee) = g)
        UNION ALL
        SELECT '테이블·시퀀스 기본 권한(postgres, public)에 ' || g || ' 없음', NOT EXISTS (
            SELECT 1 FROM pg_default_acl d, aclexplode(d.defaclacl) a
            WHERE pg_get_userbyid(d.defaclrole) = 'postgres' AND d.defaclnamespace = 'public'::regnamespace
              AND d.defaclobjtype IN ('r', 'S') AND pg_get_userbyid(a.grantee) = g)
        FROM (VALUES ('anon'), ('authenticated'), ('service_role')) AS gr(g)
        UNION ALL
        -- 앞으로 만들 테이블이 개발 계정에 자동으로 DML을 주는 기본 권한이 있어야 합니다.
        SELECT '기본 권한(postgres, public)에 my_cheongyak_dev DML 있음',
               (SELECT count(*) FROM pg_default_acl d, aclexplode(d.defaclacl) a
                WHERE pg_get_userbyid(d.defaclrole) = 'postgres' AND d.defaclnamespace = 'public'::regnamespace
                  AND d.defaclobjtype = 'r' AND pg_get_userbyid(a.grantee) = 'my_cheongyak_dev'
                  AND a.privilege_type IN ('SELECT', 'INSERT', 'UPDATE', 'DELETE')) = 4
    )
    SELECT count(*), array_agg(name ORDER BY name) FILTER (WHERE NOT ok) INTO total, fails FROM chk;

    IF fails IS NOT NULL THEN
        RAISE EXCEPTION E'권한 점검 실패 (% 건 중 % 건)\n  - %', total, cardinality(fails), array_to_string(fails, E'\n  - ');
    END IF;
    RAISE NOTICE '권한 점검 통과: % 건', total;
END
$verify$;

ROLLBACK;
