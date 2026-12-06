-- 0132: 곡 원천 어휘에 「회차 인포박스」를 더한다 — 사람이 음악 페이지를 찾아 등록하지 않아도 되게.
--
-- 종전 원천은 둘이었다: 작품 레벨 음악 페이지의 표(`wiki_catalog`)와 수기 등록(`manual`). 표 경로는
-- 실물을 정확히 읽지만 **사람이 먼저 설정해야 한다** — 그 작품의 음악 문서 이름과 절 이름을 찾아
-- 프로파일에 넣어야 하고, 넣지 않으면 수집이 통째로 스킵된다(실측: 원피스 곡 0건의 원인이 코드가
-- 아니라 이 설정 결손이었다). 게다가 그 값을 넣을 계약 쓰기 표면이 없어 어드민은 손댈 수도 없었다.
--
-- 회차 문서의 인포박스에 그 회차의 오프닝·엔딩이 이미 렌더돼 있다. 원문(위키텍스트)에는 없고
-- 틀이 렌더 시점에 회차 번호로 채워 넣는 값이라 종전에는 안 보였다 — 회차 문서 인포박스 파라미터의
-- `Ad`·`Ed`는 곡이 아니라 작화감독·감독이다(실측). 렌더 결과를 읽으면 그 자리가 열린다.
--
-- **표보다 나은 원천이다**: 회차별 정답이 직접 나와 범위 표기("1-47, 1000")를 해석하고 회차 축에
-- 전개하는 단계가 사라지고, 교체 경계도 틀이 이미 맞춰 준다(실측: 31화 엔딩 교체·48화 오프닝
-- 교체가 그 회차부터 정확히 바뀐다). 칸이 없는 위키는 빈 산출이 정상이고 그 작품은 수기 채널이 받는다.
--
-- 기존 두 값은 그대로 둔다: 이미 그렇게 등록된 작품이 있고, 인포박스에 곡 칸이 없으면서 작품 음악
-- 표는 있는 위키가 존재할 수 있다.

ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_music_source_ck;

ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_music_source_ck CHECK (
        music_source IN ('none', 'wiki_catalog', 'manual', 'episode_infobox')
    );

COMMENT ON COLUMN onboarding_config.music_source IS
    '삽입곡 원천 선언 — none | wiki_catalog(작품 음악 표·프로파일 설정 필요) | manual(수기 등록) '
    '| episode_infobox(회차 문서 인포박스 — 선행 설정 없음)';
