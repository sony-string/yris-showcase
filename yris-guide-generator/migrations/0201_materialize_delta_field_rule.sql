-- 0201 · materialize 소유 · 사실 필드 규칙 표 `delta_field_rule` + 계약 뷰 `contract.v_delta_field_rule`
--
-- 어드민 사실 목록은 고치기 폼을 블록 × 항목 경로 × 필드의 규칙으로 그린다 — 고칠 수 있는 칸, 닫힌 값의 허용
-- 목록과 한국어 이름표, 빈 값 허용, 배열 하한. 정본은 파이프라인 추출 어휘이고 어드민은 사본을 두지 않는다.
--
-- 행은 코드가 만든다(`pipeline.materialize.field_rule.render_seed_sql`) — 아래 생성 구간을 손으로 고치지 않는다.
-- 규칙이 바뀌면 그 구간만 든 새 마이그레이션을 더한다(정적 테스트가 마지막 생성 구간과 코드 출력을 맞댄다).
-- 저장된 사실의 어휘 기준이다: 추출이 이름으로 받는 칸은 참조 칸(`characterEntityId`·`userEntityId`)으로 선다.
-- 시즌 요약은 사실이 없어 행이 없다.
--
--   item_path   숫자 마디 없는 항목 경로('' = payload 루트)
--   value_kind  text · text_list · closed_one · closed_many · flag · ref · item_array · code_owned
--   editable    (뷰) 값으로 고칠 수 있는 종류 — text · text_list · closed_one · closed_many · flag

CREATE TABLE IF NOT EXISTS delta_field_rule (
    block_type        TEXT NOT NULL
                      CHECK (block_type IN ('episode-summary', 'character-graph', 'season-summary',
                                            'clue-board', 'timeline', 'music-releases', 'world-memo',
                                            'battle-record', 'deduction-board', 'ability-table')),
    item_path         TEXT NOT NULL,
    field             TEXT NOT NULL,
    value_kind        TEXT NOT NULL
                      CHECK (value_kind IN ('text', 'text_list', 'closed_one', 'closed_many', 'flag',
                                            'ref', 'item_array', 'code_owned')),
    allowed_values    TEXT[] NOT NULL DEFAULT '{}',
    allowed_labels_ko TEXT[] NOT NULL DEFAULT '{}',
    allow_empty       BOOLEAN NOT NULL DEFAULT false,
    min_items         INTEGER,
    max_items         INTEGER,
    topic             BOOLEAN NOT NULL DEFAULT false,
    label_ko          TEXT,
    sort_order        INTEGER NOT NULL,
    PRIMARY KEY (block_type, item_path, field),
    CONSTRAINT delta_field_rule_closed_values_ck
        CHECK ((value_kind IN ('closed_one', 'closed_many')) = (cardinality(allowed_values) > 0)),
    CONSTRAINT delta_field_rule_value_labels_ck
        CHECK (cardinality(allowed_labels_ko) = cardinality(allowed_values))
);

COMMENT ON TABLE delta_field_rule IS
    '사실 필드 규칙(블록 × 항목 경로 × 필드) — 파이프라인 코드가 생성한 적재문으로만 채운다';

-- BEGIN generated: pipeline.materialize.field_rule.render_seed_sql
DELETE FROM delta_field_rule;
INSERT INTO delta_field_rule (block_type, item_path, field, value_kind, allowed_values, allowed_labels_ko, allow_empty, min_items, max_items, topic, label_ko, sort_order) VALUES
    ('episode-summary', '', 'synopsisText', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '줄거리', 1),
    ('episode-summary', '', 'summaryBase', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '요약 카드', 2),
    ('episode-summary', 'summaryBase', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 3),
    ('episode-summary', 'summaryBase', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 4),
    ('character-graph', '', 'characters', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, 1, false, '인물', 1),
    ('character-graph', 'characters', 'entityId', 'ref', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, NULL, 2),
    ('character-graph', 'characters', 'alias', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '별칭', 3),
    ('character-graph', 'characters', 'groupTag', 'text_list', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '소속', 4),
    ('character-graph', 'characters', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 5),
    ('character-graph', 'characters', 'subDescription', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '세부 항목', 6),
    ('character-graph', 'characters.subDescription', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 7),
    ('character-graph', 'characters.subDescription', 'content', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '내용', 8),
    ('character-graph', 'characters', 'relations', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '관계', 9),
    ('character-graph', 'characters.relations', 'characterEntityId', 'ref', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '상대 인물', 10),
    ('character-graph', 'characters.relations', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '관계 설명', 11),
    ('character-graph', 'characters.relations', 'typeTag', 'closed_many', ARRAY['family', 'friend', 'mentor', 'colleague', 'hierarchy', 'pact', 'guardian', 'other']::TEXT[], ARRAY['가족', '친구', '사제', '동료', '상하', '계약', '보호', '기타']::TEXT[], false, 1, NULL, false, '관계 종류', 12),
    ('character-graph', 'characters.relations', 'lineTag', 'closed_one', ARRAY['Affinity', 'Hostility', 'Neutral', 'Mixed']::TEXT[], ARRAY['호감', '적대', '중립', '복합']::TEXT[], false, NULL, NULL, false, '감정', 13),
    ('clue-board', '', 'clue', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '단서', 1),
    ('clue-board', 'clue', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, true, '제목', 2),
    ('clue-board', 'clue', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 3),
    ('timeline', '', 'timeline', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '사건', 1),
    ('timeline', 'timeline', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, true, '제목', 2),
    ('timeline', 'timeline', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 3),
    ('music-releases', '', 'music', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, 1, false, '곡', 1),
    ('music-releases', 'music', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, true, '곡명', 2),
    ('music-releases', 'music', 'type', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '종류', 3),
    ('music-releases', 'music', 'artist', 'text', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '가수', 4),
    ('music-releases', 'music', 'lastEpisode', 'code_owned', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, NULL, 5),
    ('world-memo', '', 'worldMemo', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '설정', 1),
    ('world-memo', 'worldMemo', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, true, '제목', 2),
    ('world-memo', 'worldMemo', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 3),
    ('battle-record', '', 'note', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '비고', 1),
    ('battle-record', '', 'battle', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '전투', 2),
    ('battle-record', 'battle', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '이름', 3),
    ('battle-record', 'battle', 'titleSub', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '부제', 4),
    ('battle-record', 'battle', 'place', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '장소', 5),
    ('battle-record', 'battle', 'cause', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '원인', 6),
    ('battle-record', 'battle', 'sidesLabel', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '진영 표기', 7),
    ('battle-record', 'battle', 'sides', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '진영', 8),
    ('battle-record', 'battle.sides', 'name', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '진영 이름', 9),
    ('battle-record', 'battle.sides', 'forces', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '병력', 10),
    ('battle-record', 'battle.sides.forces', 'role', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '역할', 11),
    ('battle-record', 'battle.sides.forces', 'members', 'text_list', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '구성원', 12),
    ('battle-record', 'battle', 'result', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '결과', 13),
    ('battle-record', 'battle', 'aftermath', 'text_list', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '여파', 14),
    ('battle-record', 'battle', 'fought', 'flag', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '교전 있음', 15),
    ('battle-record', 'battle', 'concluded', 'flag', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '이 회차에 끝남', 16),
    ('deduction-board', '', 'scope', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, true, '대상', 1),
    ('deduction-board', 'columns', 'fact', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '사실', 2),
    ('deduction-board', 'columns.fact', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 3),
    ('deduction-board', 'columns.fact', 'detail', 'text', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '세부', 4),
    ('deduction-board', 'columns', 'evidence', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '근거', 5),
    ('deduction-board', 'columns.evidence', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 6),
    ('deduction-board', 'columns.evidence', 'detail', 'text', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '세부', 7),
    ('deduction-board', 'columns', 'inference', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '추론', 8),
    ('deduction-board', 'columns.inference', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 9),
    ('deduction-board', 'columns.inference', 'detail', 'text', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '세부', 10),
    ('deduction-board', 'columns', 'suspicion', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '의심', 11),
    ('deduction-board', 'columns.suspicion', 'title', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '제목', 12),
    ('deduction-board', 'columns.suspicion', 'detail', 'text', '{}'::TEXT[], '{}'::TEXT[], true, NULL, NULL, false, '세부', 13),
    ('ability-table', '', 'rows', 'item_array', '{}'::TEXT[], '{}'::TEXT[], false, 1, NULL, false, '능력 행', 1),
    ('ability-table', 'rows', 'userEntityId', 'ref', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '사용자', 2),
    ('ability-table', 'rows', 'ability', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '능력', 3),
    ('ability-table', 'rows', 'description', 'text', '{}'::TEXT[], '{}'::TEXT[], false, NULL, NULL, false, '설명', 4);
-- END generated

CREATE OR REPLACE VIEW contract.v_delta_field_rule
WITH (security_invoker = false) AS
SELECT
    r.block_type,
    r.item_path,
    r.field,
    r.value_kind,
    r.allowed_values,
    r.allowed_labels_ko,
    r.allow_empty,
    r.min_items,
    r.max_items,
    r.topic,
    r.label_ko,
    r.sort_order,
    r.value_kind IN ('text', 'text_list', 'closed_one', 'closed_many', 'flag') AS editable
FROM delta_field_rule r;

COMMENT ON VIEW contract.v_delta_field_rule IS
    '사실 필드 규칙 — 어드민 사실 목록 고치기 폼의 칸·닫힌 값·이름표(행 = 블록 × 항목 경로 × 필드)';

-- 어드민 계정만 읽는다(챗봇 계정에는 주지 않는다 — 챗봇 근거 뷰 셋만 읽는다).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT ON contract.v_delta_field_rule TO admin_api;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_delta_field_rule TO yris_admin_api;
    END IF;
END
$$;
