-- 개발 계정(mc_*)으로 접속해 실행하는 점검입니다. 모든 변경은 ROLLBACK됩니다(guest_draft ID 번호만 하나 건너뜁니다).
--   psql -X -v ON_ERROR_STOP=1 -f scripts/shared-dev/03-verify-as-dev.sql   (PG* 환경변수는 본인 계정)
\set ON_ERROR_STOP on
BEGIN;
SELECT current_user AS 접속_계정;

-- 허용되어야 하는 동작: 조회, 그리고 앱이 하는 쓰기(IDENTITY INSERT 포함).
SELECT count(*) AS announcements FROM announcement;
INSERT INTO guest_draft (token_hash, answers, created_at, expires_at)
VALUES ('verify-' || md5(random()::text), '{}'::jsonb, now(), now() + interval '168 hours');
UPDATE guest_draft SET answers = '{"k":1}'::jsonb WHERE token_hash LIKE 'verify-%';
DELETE FROM guest_draft WHERE token_hash LIKE 'verify-%';

-- 거부되어야 하는 동작: 하나라도 성공하면 이 스크립트가 오류로 끝납니다.
DO $deny$
DECLARE
    stmt text;
BEGIN
    FOREACH stmt IN ARRAY ARRAY[
        'CREATE TABLE zz_probe (id int)',
        'TRUNCATE announcement',
        'SELECT count(*) FROM flyway_schema_history',
        'ALTER TABLE announcement ADD COLUMN zz_probe int',
        'DROP TABLE guest_draft',
        'DELETE FROM flyway_schema_history',
        'CREATE ROLE zz_probe',
        'SET ROLE postgres'
    ] LOOP
        BEGIN
            EXECUTE stmt;
            RAISE EXCEPTION '허용되면 안 되는데 성공: %', stmt USING ERRCODE = 'P0001';
        EXCEPTION WHEN insufficient_privilege THEN
            RAISE NOTICE '거부됨(정상): %', stmt;
        END;
    END LOOP;
END
$deny$;
ROLLBACK;
