-- #246: 프로필 전체 교체가 쓰는 영속성 지원.
-- 1) 세대원 과거 주택 보유 컬럼 이름을 API(ownsHomePreviously)와 맞춥니다. 값과 소유 관계는 바뀌지 않습니다.
--    신청자(member_profile)·배우자(member_profile_spouse)의 컬럼은 대상이 아닙니다.
ALTER TABLE member_household_member RENAME COLUMN owned_home_previously TO owns_home_previously;

-- 2) 순서 교환(0<->1)을 한 문장으로 하려면 UNIQUE를 문장 끝에서 검사해야 합니다.
--    INITIALLY IMMEDIATE라서 중복을 즉시 거부하는 기본 동작은 그대로이고, 트랜잭션 끝까지 미루지는 않습니다.
ALTER TABLE member_household_member DROP CONSTRAINT member_household_member_member_id_sort_order_key;
ALTER TABLE member_household_member
    ADD CONSTRAINT member_household_member_member_id_sort_order_key
    UNIQUE (member_id, sort_order) DEFERRABLE INITIALLY IMMEDIATE;

ALTER TABLE member_owned_home DROP CONSTRAINT member_owned_home_member_id_sort_order_key;
ALTER TABLE member_owned_home
    ADD CONSTRAINT member_owned_home_member_id_sort_order_key
    UNIQUE (member_id, sort_order) DEFERRABLE INITIALLY IMMEDIATE;
