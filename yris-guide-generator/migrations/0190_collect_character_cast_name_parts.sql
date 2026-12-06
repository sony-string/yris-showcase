-- 0190 · collect 소유 · `character_cast`(0146) 확장 — AniList 이름·성 조각
--
-- 존재 이유: 자막 줄거리 단계의 이름표는 「N화까지 대사에서 실제로 불린 조각」만 허용한다. 성이나
-- 이름 한쪽만 불렸으면 그 조각만 열리고(전체 이름이 늦게 불리는 인물이 대부분이다), 그 조각이 영문
-- 표기의 어느 낱말에 대응하는지가 이 두 칸이다. `name_full`을 공백으로 갈라 대신하면 한 덩어리 별칭
-- (「Senshi Gorilla」 같은 통칭)이 둘로 갈려 앞 낱말 하나가 이름처럼 열린다.
--
-- ⚠️ NULL 허용이다. AniList가 비워 둔 인물(외자 이름·통칭만 있는 인물)은 조각이 없는 것이 사실이고,
--    빈 문자열이나 `name_full`로 채우면 「조각을 안다」는 거짓이 된다.
-- ⚠️ 출연 목록 변경 감지(재물질화 트리거)는 (라틴 표기·비중·별칭 두 배열)만 비교한다 — 이 두 칸이
--    처음 채워지는 재수집이 전 작품 재물질화 스윕을 일으키지 않는다. 조각은 렌더 입력이 아니다.

ALTER TABLE character_cast
    ADD COLUMN IF NOT EXISTS name_first TEXT,
    ADD COLUMN IF NOT EXISTS name_last  TEXT;
