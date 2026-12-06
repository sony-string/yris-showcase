-- 0090 · collect 소유 · anime_song_issue(신설) — 곡 카탈로그 행 중 자산이 되지 못한 것
--
-- 존재 이유: 카탈로그 정규화가 떨어뜨린 행이 잡 안에서만 존재했다. 종류 어휘 밖·범위 해석 불가·
-- 축 밖 범위는 그 행만 빼고 진행하는 격리-진행이고(표 한 줄의 표기 변형이 곡 목록 전체를 0으로
-- 만들지 않게), 사유는 관측 마커로 올라간다 — 그런데 마커는 그 실행의 진단 채널이라 잡이 끝나면
-- 사라진다. 어드민이 「무엇을 고쳐야 곡이 들어오나」를 화면에서 알려면 그 행이 남아 있어야 한다.
--
-- ⚠️ **자산 표와 나누는 이유**: 이 행들은 회차 좌표가 없다(범위를 해석하지 못했거나 축 밖이다).
--    같은 표에 앉히면 `start_ordinal NOT NULL`을 풀어야 하고, 그 순간 결정론 delta 경로가 좌표
--    없는 행을 만나 조용히 건너뛰거나 축 밖 delta를 찍는다 — 자산 표의 제약이 지키던 성질이 통째로
--    무너진다. 진단은 진단 표에 둔다.
-- ⚠️ **kind·title·episode_range는 소스 원 표기 그대로**다(어휘 CHECK 없음). 「종류가 어휘 밖」이
--    사유인 행이 있어서, 어휘를 강제하면 그 갈래가 애초에 적재되지 못한다. 어드민은 원 표기를 보고
--    무엇이 어긋났는지 판단한 뒤 곡 등재 계약으로 바로잡는다(그 표면이 편집 수단이다).
-- ⚠️ **행 수명 = 마지막 카탈로그 수집**이다. 수집 시점에 그 작품 집합을 권위적으로 교체하므로
--    (요약 격리 0015와 같은 규율), 위키가 표기를 고쳐 파싱이 성공하면 다음 수집에서 행이 사라진다.
--    사유를 누적하면 이미 해소된 것이 검수 화면에 영원히 남는다.
-- ⚠️ 수기 등록분은 여기 오지 않는다 — 등록 계약이 범위 해석 실패를 **적재 시점에 거부**하므로
--    (`build_manual_song`), 사람 입력에는 해석 못 한 채 남는 행이라는 상태가 없다.

CREATE TABLE IF NOT EXISTS anime_song_issue (
    anime_id       BIGINT NOT NULL,          -- yris_core.anime PK 논리 참조(잠정 BIGINT)
    title          TEXT   NOT NULL,          -- 소스 원 표기(곡명 — 재등재 호출의 키)
    kind           TEXT   NOT NULL,          -- 소스 원 표기(어휘 밖일 수 있다 — 그것이 사유인 행이 있다)
    artist         TEXT   NOT NULL DEFAULT '',
    episode_range  TEXT   NOT NULL DEFAULT '',  -- 소스 원 표기("1-47, 1000" · 해석 실패 대상)
    reason         TEXT   NOT NULL,          -- 정규화가 이 행을 뺀 갈래
    recorded_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    -- 정체 = 그 표 한 줄이 준 값 전부. 곡명만으로 잡으면 같은 곡의 OP·ED 두 줄이 하나로 접혀
    -- 어드민이 고칠 대상 하나를 못 본다.
    PRIMARY KEY (anime_id, title, kind, episode_range),

    -- 어휘는 코드의 제외 갈래 그대로다(`pipeline.collect.music`). 마커 어휘 전체가 아니라
    -- **행을 떨어뜨린 3종**만 — 나머지(빈 표·범위 밖·키 충돌)는 행 단위 진단이 아니다.
    CONSTRAINT anime_song_issue_reason_ck CHECK (
        reason IN ('music_kind_unknown', 'music_range_unparsed', 'music_range_off_axis')
    )
);

-- 소비는 작품 단위 전량 읽기(검수 표면이 곡 목록과 함께 낸다).
CREATE INDEX IF NOT EXISTS anime_song_issue_by_anime
    ON anime_song_issue (anime_id, title);
