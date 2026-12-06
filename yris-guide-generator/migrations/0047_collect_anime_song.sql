-- 0047 · collect 소유 · anime_song(신설) — 작품 음악 자산(곡 목록 원천 2채널의 착지점)
--
-- 삽입곡 블록(06)의 곡 목록은 **줄거리 추출로 나오지 않는다**(실측: 회차 페이지에 음악 정보
-- 원리적 부재 → 종전 LLM 경로가 구조적 0건). 원천을 2채널로 확정하고 둘 다 이 표에 앉힌다:
--   ① `provenance='collected'` — 위키 작품 음악 페이지 OP/ED 표 수집(프로파일 0046 설정 작품만)
--   ② `provenance='manual'`    — 곡 수기 등록(계약 ⑥ `contract.register_song` — 0050)
-- 표 뒤로는 유래가 산출을 가르지 않는다: 06 delta는 두 채널 공용의 **LLM 비경유 결정론 경로**가
-- 만든다(`pipeline.store_bridge.MusicDeltaAppender`). 위키별 편차(귀멸 위키엔 그 표 자체가 없다)를
-- ②가 흡수하는 구조라 채널을 표로 나누면 delta 경로가 두 벌이 된다.
--
-- ⚠️ **행 정체 = 곡명**(`btrim(title)`)이고 파생 키(슬러그·해시)를 두지 않는다: 이 표의 쓰기 경로가
--    파이프라인(파이썬)과 계약 함수(SQL) 둘이라, 파생 규칙을 두면 두 언어가 각각 구현하게 되고
--    어긋나는 순간 같은 곡이 두 행이 된다(재등록이 교정이 아니라 추가가 되는 형태). 종류를 키에
--    넣지 않는 이유는 06 fold 주제 키가 **곡명만**으로 민팅되기 때문이다(`{작품ID}:music-releases:
--    {곡명 슬러그}` — 규약): OP·ED에 같은 곡명이 등재되면 두 행이 같은 fold 키를 내고 fold가
--    한쪽을 조용히 버린다(키별 최신 접기). 그래서 행 자체를 하나로 수렴시킨다(병합 규칙 =
--    `pipeline.collect.music.merge_song` — 더 이른 첫 등장 유지).
-- ⚠️ **회차 번호는 위키 통산 그대로**다(계약 ⓔ — 축 권위 = Fandom 통산). 표의 "1-47"은 통산 1~47이며
--    시즌·쿨 번호로 환산하지 않는다.
-- ⚠️ **공백 절단 문자류는 파이썬 `str.strip`과 맞춘다**: PG의 1인자 `btrim(text)`은 **스페이스만**
--    깎아서, 탭·개행·NBSP가 붙은 곡명이 계약 함수와 파이프라인에서 다른 값으로 저장된다(같은 곡이
--    PK 2행 — 0047이 파생 키를 없앤 이유였던 실패 형태가 공백 축에서 재현된다). 0044가 생성 열
--    문자류로 닫은 것과 같은 규율을 여기서는 절단 집합으로 편다.
-- ⚠️ `start_ordinal`이 **delta 회차 좌표**(곡의 첫 등장)다. `end_ordinal`은 자산 진단 축이고 뷰에
--    실리지 않는다(FE 계약 `06-music-releases.schema.json`에 범위 필드가 없다) — NULL = 개방 범위
--    (방영 중). 미상을 숫자로 채우지 않는다.

CREATE TABLE IF NOT EXISTS anime_song (
    anime_id       BIGINT  NOT NULL,          -- yris_core.anime PK 논리 참조(잠정 BIGINT — core 확정 종속)
    title          TEXT    NOT NULL,          -- 곡명(원 표기 = 행 정체 — 링크 질의·뷰 표시의 값)
    kind           TEXT    NOT NULL,          -- OP|ED|insert(뷰 payload `music[].type`으로 그대로 간다)
    artist         TEXT    NOT NULL DEFAULT '',  -- 가수(미상이면 빈 문자열 — 링크 질의는 곡명만)
    start_ordinal  INTEGER NOT NULL,          -- 첫 등장 통산(= 06 delta 회차 좌표)
    end_ordinal    INTEGER,                   -- 마지막 등장 통산(NULL = 개방 범위·방영 중)
    episode_range  TEXT    NOT NULL DEFAULT '',  -- 원 표기("1-47, 1000") — 파싱 결과와의 대조 축(진단)
    provenance     TEXT    NOT NULL,          -- collected|manual(수기 우선 병합의 축)
    actor_id       BIGINT,                    -- 수기 등록·교정자(감사 — 수집분은 NULL)
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- DEFAULT는 INSERT에만 걸린다 — upsert UPDATE 분기가 `updated_at = now`를 명시 SET 해야
    -- 재등록(교정) 시각이 갱신된다(갱신 트리거를 두지 않는 레포 관례 — 0025·0044 선례).
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, title),

    CONSTRAINT anime_song_kind_ck CHECK (kind IN ('OP', 'ED', 'insert')),
    CONSTRAINT anime_song_provenance_ck CHECK (provenance IN ('collected', 'manual')),
    -- 공백 곡명은 어떤 곡도 가리키지 않는 유령 행이다(계약 함수 검증의 이중 방어). 절단 집합은
    -- 파이썬 `str.strip`과 같은 축이다 — 1인자 `btrim`은 스페이스만 깎아 탭 곡명이 통과한다.
    CONSTRAINT anime_song_title_ck CHECK (btrim(title, E' \t\n\r\f\v\u00A0\u3000') <> ''),
    -- 통산 회차는 1-기반이고 끝은 시작 이상이다. 위반은 축 밖 delta(어느 뷰에도 안 실리면서 격리율만
    -- 오염시키는 행)의 직접 원인이라 스키마에서 닫는다.
    CONSTRAINT anime_song_start_ck CHECK (start_ordinal >= 1),
    CONSTRAINT anime_song_span_ck CHECK (end_ordinal IS NULL OR end_ordinal >= start_ordinal)
);

-- 소비는 작품 단위 전량 읽기(작품당 행이 곡 수 규모 — delta append가 첫 등장 순으로 돈다).
CREATE INDEX IF NOT EXISTS anime_song_by_anime
    ON anime_song (anime_id, start_ordinal, title);
