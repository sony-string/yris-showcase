-- 0034 · process 소유 · glossary_entry 폐용 KO 표기(0012 확장 — 표기 반영 권위 채널)
--
-- **표기 반영 권위 = gate② 결정적 교체**다("localize 재실행·캐시
-- 무효화 아님"). 그런데 교정 전 렌더/번역 캐시에 남은 **옛 등재 표기**는 EN 원어가 아니라 한국어라,
-- gate②의 `surface_en → display_ko` 교체 규칙만으로는 잡히지 않는다. 그 결과 교정이 실제로 렌더에
-- 닿는 유일한 경로가 "번역 모델이 주입된 용어를 따라줬는가"가 되어 **권위가 LLM으로 넘어간다**.
--
-- 그래서 교정 소화가 대체한 옛 표기를 행에 남긴다 — 계약 표면(`v_glossary_queue`) 컬럼이 아니라
-- 렌더 입력이며, gate②가 "옛 표기 → 등재 표기"를 결정적으로 교체하는 데 쓴다. 재번역 경로를
-- 만들지 않고 등재 표기 권위를 단일화하는 최소 축이다.
--
-- ⚠️ 이 컬럼은 **누적**이다(연속 교정 시 옛 표기가 쌓인다): 한 번의 교정만 남기면 A→B→C 교정에서
--    A 표기가 남은 오래된 뷰가 영영 교정되지 않는다. 현재 등재 표기와 같은 값은 담지 않는다
--    (자기 자신으로의 교체는 무의미하고 진단만 오염시킨다).
-- ⚠️ 0012는 불변 장부라 추가형 ALTER로 얹는다(선례 0028·0031).

ALTER TABLE glossary_entry
    ADD COLUMN IF NOT EXISTS superseded_display_ko TEXT[] NOT NULL DEFAULT '{}';

-- 현 등재 표기가 폐용 목록에 들어 있으면 그 순간 gate②가 X→X 교체를 돌린다(무의미·진단 오염).
-- 코드 레이어(`glossary.apply_manual_correction`)가 같은 규칙을 집행하며, 여기 CHECK는 그 이중 방어다.
ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_superseded_excludes_current_ck;
ALTER TABLE glossary_entry
    ADD CONSTRAINT glossary_entry_superseded_excludes_current_ck CHECK (
        display_ko IS NULL OR NOT (display_ko = ANY (superseded_display_ko))
    );
