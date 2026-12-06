-- 0179 · subtitle 소유 · subtitle_name_fragment — 자막이 확인해 준 이름 조각(읽기 병기·구분자를 넣어 쓴 줄).
--
-- 대사 이름 조각 스캔은 성이나 이름 한쪽으로 부르는 호명(「伏黒」·「アネモネ」)을 잡는다. 3자 이상 한자 이름의
-- 앞·뒷부분과 구분자 없는 원어명의 두 부분은 무관한 낱말과 같은 글자열일 몫이 커서, 자막이 그 조각을
-- 「조각(읽기)」로 쓰고 읽기가 그 인물의 라틴명 토큰과 같거나, 원어명을 둘로 갈라 구분자를 넣어 쓴 회차부터만
-- 조각으로 쓴다. 그 확인은 앞 회차 자막에 있을 수 있고(19작품 재생: 확인으로 열린 55명 중 18명) 자막 원문은
-- 저장하지 않으므로, 회차마다 확인된 조각을 남겨 다음 회차 파생과 재처리가 읽는다.
-- 원문 비저장: 조각 문자열·인물 참조·회차만 남는다. 결정적 산출이라 버전 이력 없이 그 회차를 통째로 교체한다.
-- 코드가 이 표에 쓰므로 코드 배포보다 먼저 적용한다.
CREATE TABLE IF NOT EXISTS subtitle_name_fragment (
    anime_id         BIGINT  NOT NULL,
    episode_ordinal  INTEGER NOT NULL,          -- 확인된 통산 회차(코드 스탬프)
    surface          TEXT    NOT NULL,          -- 확인된 조각(NFKC — 대사 스캔이 찾는 문자열 그대로)
    entity_ref       TEXT    NOT NULL,          -- 그 조각을 가진 인물(character_cast.entity_ref)
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal, surface, entity_ref)
);
