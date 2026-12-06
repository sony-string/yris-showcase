-- 0113 · publish 소유(계약 뷰 1종 개정) · 보강 후보 검수 큐에 후보의 내용
--
-- 실검수에서 어드민이 이 큐에서 본 것은 후보 id(UUID)와 조건 5종 체크뿐이었다. 무엇을 승격하고
-- 무엇을 반려할지는 **후보가 무슨 말을 하는가**에 걸리는데 그 본문이 표면에 없었다 — 체크 다섯 개는
-- 「왜 자동으로 안 올라갔는가」만 답하고 「올려도 되는가」는 답하지 않는다. 조건이 하나 떨어진 후보와
-- 넷 떨어진 후보가 화면에서 같은 모양이고, 어느 쪽도 읽을 문장이 없으니 판단은 사실상 동전 던지기다.
--
-- 백킹에는 처음부터 다 있었다: `enrichment_candidate`(0019)가 제안 본문(`delta_payload`)·인용 줄
-- 앵커(`line_anchors`)·판정 시 임계값(`t_snapshot`)·하네스 지적(`harness_stop_reason`·
-- `harness_findings`)을 이미 들고 있고, 여기서 새로 적재하는 값은 없다. 표면만 없던 공백이다.
--
-- 조건 판정과 그 판정의 재료를 나란히 세우는 것이 이 개정의 규율이다. 신뢰도만 있고 그때의 임계값이
-- 없으면 0.72가 통과선 위인지 아래인지 화면에서 알 수 없고(임계값은 잡 설정 스냅샷이라 후보마다
-- 다를 수 있다), 하네스 통과 여부만 있고 지적이 없으면 무엇을 고치라는 말인지 알 수 없다.
--
-- ⚠️ **인용 원문 발췌는 싣지 않는다 — 저장 자체가 없다.** 자막 원문은 영속 금지라 보강 인용의 발췌·
--    주장 서술은 검증 직후 버려지는 전이 값이고, 남는 영속 앵커는 줄 번호뿐이다. 없는 값을 지어내
--    채우는 대신 그 앵커를 싣는다 — 어드민은 줄 번호로 자막 소스를 열어 근거를 직접 본다.
-- ⚠️ 안 싣는 백킹 열의 근거: `reject_reason`·`promoted_delta_id`는 이 뷰의 술어(`pending_human`)
--    아래에서 언제나 빈 값이다(반려 사유는 `rejected` 행에, 승격된 delta id는 승격 행에 실린다) —
--    상시 빈 열은 화면에 「사유 없음」이라는 없는 사실을 만든다. `state`는 술어로 고정돼 행마다 같다.
--
-- 추가형이다 — 기존 10열의 이름·타입·순서가 그대로고 행 모수(`pending_human`)도 불변이라
-- `CREATE OR REPLACE VIEW`가 적용되고 기존 GRANT가 보존된다(새 GRANT 불요).
-- ⚠️ 회차 제목은 `anime_meta_episode`(0026, collect 소유)를 읽는다 — 뷰는 소유자 권한으로 읽으므로
--    admin 계정에 그 표의 GRANT를 새로 주지 않는다(raw 미GRANT 유지). 조회는 그 표의 기본키가 받는다.

CREATE OR REPLACE VIEW contract.v_enrichment_queue AS
SELECT
    ec.candidate_id,
    ec.anime_id,
    ec.episode_ordinal AS episode_n,         -- 정본 0019 컬럼명 → 계약 노출명(episode_n) 별칭(통합 재배선)
    ec.block_type,
    ec.confidence_score,
    ec.condition_line_cite,
    ec.condition_confidence,
    ec.condition_no_forward_bleed,
    ec.condition_harness,
    ec.condition_no_new_entity,
    -- 제안 본문 — 승격하면 delta로 들어가는 그 문장이다. 이 큐에서 사람이 읽는 본체.
    -- 구조가 깨져 본문 키가 없는 행은 빈 문자열이다(NULL과 빈 본문을 화면이 갈라 읽을 이유가 없다).
    COALESCE(ec.delta_payload ->> 'content', '')             AS candidate_content,
    -- 구조 본문 전량(블록·본문·참조 엔티티) — 승격 시 append되는 payload 그대로. 본문 밖 키까지
    -- 보여야 「무엇이 delta가 되는가」가 화면과 저장에서 갈리지 않는다.
    ec.delta_payload                                         AS candidate_payload,
    -- 근거 줄 번호(원문 비저장 체제의 영속 앵커 — 발췌 원문은 위 주석대로 저장되지 않는다).
    ec.line_anchors                                          AS citation_lines,
    -- 후보가 참조하는 기존 엔티티 키 목록 — 수용 조건 ⑤(신규 엔티티 없음)가 걸린 자리를 가리킨다.
    COALESCE(ec.delta_payload -> 'entity_refs', '[]'::jsonb) AS entity_refs,
    -- 판정 시 임계값(잡 설정 스냅샷) — 신뢰도 옆에 이 값이 없으면 조건 ②를 읽을 수 없다.
    ec.t_snapshot                                            AS threshold_t,
    -- 하네스 정지 사유·지적 — 조건 ④가 왜 떨어졌고 무엇을 고쳐야 하는가.
    ec.harness_stop_reason,
    ec.harness_findings,
    -- 대상 회차의 사람-읽기 제목(KO 우선 · 미확보 시 EN · 둘 다 없으면 NULL). 통산 회차 숫자만으로는
    -- 어드민이 어느 이야기의 보강인지 모른 채 본문을 읽는다. 미확보를 빈 제목으로 지어내지 않는다.
    (SELECT COALESCE(ame.episode_title_ko, ame.episode_title_en)
       FROM anime_meta_episode ame
      WHERE ame.anime_id = ec.anime_id
        AND ame.episode_ordinal = ec.episode_ordinal)        AS target_label
FROM enrichment_candidate ec
WHERE ec.state = 'pending_human';            -- 정본 0019 상태 컬럼 = state(미통과·비차단만)
