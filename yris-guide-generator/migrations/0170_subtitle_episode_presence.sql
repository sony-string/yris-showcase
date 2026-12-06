-- 0170 · subtitle 소유 · episode_presence — 회차 등장 인물 근거(자막 화자 표기·이름 언급).
--
-- 능력표가 「이번 회차에 나온 인물의 능력」을 실으려면 그 회차에 누가 나왔는지가 결정적으로 있어야 한다.
-- 위키 회차 문서의 등장 인물 절은 위키마다 있고 없어서 쓰지 않는다. 자막은 전 작품이 같은 경로로 오고,
-- 일본어 CC 트랙은 대사 앞에 화자를 「（エレン）」처럼 적는다(실측 진격거 37화: 82줄·화자 24종).
-- 화자 표기(말했다 = 화면에 있다)와 이름 언급(대사가 이름을 불렀다)을 수집 캐릭터 참조에 잇는다.
-- 원문 비저장: 표기·줄 번호만 남는다(subtitle_fact와 같은 규율). 결정적 산출이라 버전 이력 없이 그
-- (회차×트랙)을 통째로 교체한다(delta_usage_mark와 같은 갈래).
CREATE TABLE IF NOT EXISTS episode_presence (
    anime_id         BIGINT  NOT NULL,
    episode_ordinal  INTEGER NOT NULL,          -- 통산 회차(코드 스탬프)
    track            TEXT    NOT NULL CHECK (track IN ('sdh', 'cc', 'plain')),
    surface          TEXT    NOT NULL,          -- 자막이 부른 표기 그대로(괄호 안 화자 / 언급 표면)
    evidence         TEXT    NOT NULL CHECK (evidence IN ('speaker', 'mention')),
    entity_ref       TEXT    NOT NULL DEFAULT '',  -- character_name.entity_ref로 이은 값(못 이으면 빈 문자열)
    line             INTEGER NOT NULL DEFAULT 0,   -- 최초 등장 줄 번호(원문 비저장 무저촉)
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal, track, evidence, surface)
);

-- 물질화가 작품 단위로 읽어 회차별로 묶는다.
CREATE INDEX IF NOT EXISTS episode_presence_anime_episode
    ON episode_presence (anime_id, episode_ordinal);
