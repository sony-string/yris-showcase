-- 0146 · collect 소유 · character_cast
-- 출연 목록 — 소스(AniList)가 선언한 이 작품의 인물 집합 정본. 추가형 표다(기존 표 비침범).
--
-- 존재 이유: 인물 엔티티 민팅이 LLM 자유 문자열이라, 원작 위키의 정체 표기·무명 지칭이 인물로
-- 서서 인물관계도·글로서리에 실렸다(실측 — 「피메일 버글러」 인물 등재, 정체 별칭의 별개 인물화).
-- 소스 인물 목록과의 대조 축이 없어서 생긴 공백이고, 이 표가 그 축이다. 소비는 표출 게이트
-- (인물관계도 resolve·글로서리 인물 등재)와 가면↔본명 링크 생산 — 민팅·사실 축적은 건드리지
-- 않는다(민팅 층 거부는 사실째 소실 위험으로 기각된 전례가 있다).
--
-- ⚠️ **이름 2표기(0117 `character_name`)와 다른 표인 이유**: 그 표는 원어 표기를 실제로 든 인물만
--    싣는 표기 연결 축이다. 이 표는 인물 집합 정본이라 라틴 표기뿐인 인물도 실린다.
-- ⚠️ **비중(role)은 소스 어휘 그대로**(MAIN|SUPPORTING|BACKGROUND, 결측 '') — 우리 enum이 아니라
--    CHECK를 걸지 않는다(소스가 어휘를 늘리면 수집이 죽는 방향). BACKGROUND 행도 남긴다:
--    제외 판단은 대조 사전 몫이고, 남긴 행이 「왜 이 인물이 안 나오나」의 답이다.
-- ⚠️ **별칭 두 배열은 원문 그대로**(괄호 병기 분리는 대조 사전 몫 — 파싱 규칙이 저장과 대조
--    두 곳에 갈리면 어긋난 쪽이 조용히 매칭을 놓친다).

CREATE TABLE IF NOT EXISTS character_cast (
    anime_id            BIGINT NOT NULL,
    entity_ref          TEXT NOT NULL,                   -- 캐릭터 엔티티 참조(작품 네임스페이스 slug 힌트)
    name_full           TEXT NOT NULL,                   -- 라틴 표기(대조 사전의 본명 축)
    name_native         TEXT,                            -- 원어 표기(가나·한자 — 결측 NULL)
    role                TEXT NOT NULL DEFAULT '',        -- 소스 비중 분류(시즌 간 최고 등급 병합값)
    alt_names           JSONB NOT NULL DEFAULT '[]',     -- 일반 별칭(표기 변형·통칭)
    alt_spoiler_names   JSONB NOT NULL DEFAULT '[]',     -- 정체 별칭(가면 후보)
    provenance_source   TEXT NOT NULL DEFAULT 'anilist',
    provenance_revision TEXT NOT NULL,

    PRIMARY KEY (anime_id, entity_ref)
);
