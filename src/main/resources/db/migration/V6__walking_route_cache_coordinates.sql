-- 도보 캐시가 어느 두 지점의 경로인지 남깁니다(#190). 좌표가 바뀌면 다시 조회합니다.
-- 기존 행은 NULL이라 어떤 좌표와도 일치하지 않아 다음 조회 때 새로 채웁니다.
ALTER TABLE walking_route_cache
    ADD COLUMN origin_latitude numeric(9,6),
    ADD COLUMN origin_longitude numeric(9,6),
    ADD COLUMN destination_latitude numeric(9,6),
    ADD COLUMN destination_longitude numeric(9,6);
