-- 0079 · publish 소유 · view_suppression — 내림(억제) 장부 + 해제 함수 + 활성 억제 읽기 표면
--
-- 존재 이유: 내림이 재생성 한 번에 무효화된다. 종전 내림은 스테이징 뷰 행의 상태(`hidden`)로만
-- 남았는데 재물질화는 그 행을 새 버전 `draft`로 되돌린다 — 재승인·재게시 경로를 한 바퀴 돌면
-- 내렸다는 사실 자체가 어디에도 없어 게시본이 도로 올라간다. 노출 제어는 서빙 계층 소관이라는
-- 원칙에 맞춰 내림의 **영속 주체를 게시 계약 표면으로 옮긴다**: 이 표가 「이 뷰는 내려져 있다」의
-- 정본이고, 게시 경로가 이 표를 대조해 억제 중인 뷰의 재게시를 차단한다. 상태 머신의 어휘·전이는
-- 그대로다 — 바뀌는 것은 그 사실이 어디에 남고 누가 집행하느냐다.
--
-- **정체 축은 뷰 4튜플**(작품·경계 N·언어·블록)이다. 내림 전이도 반려 명령의 대상 키도 게시본
-- 아이템의 논리 키도 전부 이 4튜플이라, 다른 축을 쓰면 장부와 집행 대상이 어긋난다. 경계 단위로
-- 잡으면 한 블록을 내렸는데 그 회차의 다른 블록까지 함께 사라진다(내림은 블록 단위 판정이다).
-- 4튜플은 버전 축이 없어 재물질화가 새 버전을 만들어도 장부 행이 계속 그 뷰를 가리킨다 —
-- 재생성 몇 번을 돌든 억제가 유지되는 성질이 여기서 나온다.
--
-- **행은 지우지 않는다.** 해제는 삭제가 아니라 해제 스탬프이고, 재억제는 새 행이다 — 「누가 언제
-- 내렸고 누가 언제 풀었나」의 이력이 남아야 게시 판단의 감사가 성립한다. 활성 억제는 부분 유니크
-- 인덱스가 뷰당 최대 하나로 강제한다(중복 억제 = 어느 스탬프가 참인지 알 수 없는 상태).

CREATE TABLE IF NOT EXISTS view_suppression (
    suppression_id   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    anime_id         BIGINT NOT NULL,
    boundary_n       INTEGER NOT NULL,
    lang             TEXT NOT NULL,
    block_type       TEXT NOT NULL,
    suppressed_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    suppressed_by    BIGINT NOT NULL,                 -- 내린 사람(감사)
    suppress_reason  TEXT,                            -- 자유 서식 사유(소화 불가 — 원문 비저장 준수)
    released_at      TIMESTAMPTZ,                     -- NULL = 억제 중
    released_by      BIGINT,
    release_reason   TEXT,
    -- 해제 시각과 해제자는 함께만 의미가 있다(둘 중 하나만 있는 행은 감사에서 읽을 수 없다).
    CONSTRAINT view_suppression_released_ck
        CHECK ((released_at IS NULL) = (released_by IS NULL))
);

-- 활성 억제는 뷰당 최대 하나. 게시 경로의 대조 술어(`released_at IS NULL`)와 **같은 식**이라 이
-- 인덱스가 곧 그 조회의 접근 경로다.
CREATE UNIQUE INDEX IF NOT EXISTS view_suppression_active
    ON view_suppression (anime_id, boundary_n, lang, block_type)
    WHERE released_at IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- v_view_suppression — 활성 억제 목록(어드민 검수 표면 · 서빙 정리 패스 모수)
-- ══════════════════════════════════════════════════════════════════════
-- 해제분은 싣지 않는다 — 「지금 내려져 있는 것」의 목록이지 내림 이력표가 아니다. 이력은 표를 직접
-- 읽는 감사 경로 몫이다. 어댑터가 raw 표를 재조합하지 않고 이 뷰를 읽는다(큐 모수가 두 벌이 되면
-- 파이프라인이 보는 억제와 어드민이 보는 억제가 갈린다).
CREATE OR REPLACE VIEW contract.v_view_suppression AS
SELECT
    vs.anime_id,
    vs.boundary_n,
    vs.lang,
    vs.block_type,
    vs.suppressed_at,
    vs.suppressed_by,
    vs.suppress_reason
FROM view_suppression vs
WHERE vs.released_at IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- contract.release_suppression — 억제 해제(어드민 명시 명령만)
-- ══════════════════════════════════════════════════════════════════════
-- 해제는 자동으로 일어나지 않는다: 재물질화도 재승인도 이 함수를 부르지 않으므로, 어드민이 명시로
-- 풀기 전까지 억제가 유지된다. 억제 중이 아닌 뷰의 해제는 **false**다(위장 성공 금지 — 호출자가
-- 「풀었다」고 읽으면 안 되는 자리다).
-- ⚠️ 계약 관례상 actor_id는 필수인데 PG는 default 파라미터 뒤 non-default를 금지한다 →
--    actor_id DEFAULT NULL + 본문 NOT NULL 강제(선례 = 0023 계약 ②·0033 ④·0045 ⑤·0050 ⑥).
-- ⚠️ SECURITY DEFINER: admin-api는 raw `view_suppression` GRANT가 없다(anti-corruption layer).
CREATE OR REPLACE FUNCTION contract.release_suppression(
    view_key JSONB,
    actor_id BIGINT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts TIMESTAMPTZ := now();
    released BOOLEAN := false;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(판정자 감사)';
    END IF;
    IF NOT (view_key ? 'anime_id' AND view_key ? 'boundary_n'
            AND view_key ? 'lang' AND view_key ? 'block_type') THEN
        RAISE EXCEPTION 'release_suppression view_key 4튜플 필수'
                        '(anime_id,boundary_n,lang,block_type): %', view_key;
    END IF;
    IF (view_key->>'lang') NOT IN ('en', 'ko') THEN
        RAISE EXCEPTION 'release_suppression view_key.lang enum 위반: %', view_key->>'lang';
    END IF;
    -- 어휘 밖 블록을 그냥 조회로 흘리면 오타 하나가 「억제 중이 아니다」(false)로 돌아온다 —
    -- 해제가 안 먹은 이유를 어드민이 알 수 없는 형태다. 명령 적재와 같은 규칙으로 거른다.
    IF (view_key->>'block_type') NOT IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table') THEN
        RAISE EXCEPTION 'release_suppression view_key.block_type enum 위반: %',
            view_key->>'block_type';
    END IF;

    UPDATE view_suppression vs
       SET released_at = now_ts,
           released_by = release_suppression.actor_id,
           release_reason = release_suppression.reason
     WHERE vs.anime_id = (view_key->>'anime_id')::bigint
       AND vs.boundary_n = (view_key->>'boundary_n')::int
       AND vs.lang = view_key->>'lang'
       AND vs.block_type = view_key->>'block_type'
       AND vs.released_at IS NULL;
    released := FOUND;
    RETURN released;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(contract 스키마만, raw 미GRANT)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_view_suppression TO yris_admin_api;
        GRANT EXECUTE ON FUNCTION
            contract.release_suppression(JSONB, BIGINT, TEXT) TO yris_admin_api;
    END IF;
END $$;
