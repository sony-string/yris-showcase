"""localize 결정적 테스트 — 문자열 캐시·글로서리 주입·정본 강제 치환·문체 검사·실패 draft 유지.

산문 위생(구조화 채널)도 여기서 본다: 뷰의 모든 프로즈 문자열이 이 콜을 한 번씩 지나므로, 채널이
산문으로 되돌아가면 모델이 본문에 덧붙인 무엇이든 그대로 게시된다(실측 — 제목 한 줄을 옮기며
후보를 나열하고 택1을 선언한 숙고가 통째로 회차 요약 본문에 실렸다).
"""

from __future__ import annotations

import json

import pytest
from llm.prompts_materialize import LOCALIZE_PROMPT_VERSION, LOCALIZE_SYSTEM
from llm.prose_channel import PROSE_HYGIENE_RULE_EN, PROSE_TEXT_SCHEMA
from pipeline.materialize.localize import (
    InMemoryTranslationCacheStore,
    Localizer,
    TranslationCache,
    translation_namespace,
)
from pipeline.materialize.models import BLOCK_WORLD_MEMO

from tests.support.materialize import FixtureLlm, glossary

# 코드 소유 필드가 하나도 없는 블록 — 이 파일은 **값 층위**(구조 접두·비프로즈 필드명·보호 집합)만
# 본다. 계약에서 유도한 필드 경로 층위는 `test_localize_field_guard.py`가 전수로 본다.
_VALUE_LAYER_BLOCK = BLOCK_WORLD_MEMO


def test_localize_translates_prose_strings():
    """프로즈 문자열을 대상 언어로 번역(픽스처 LLM 결정적)."""
    llm = FixtureLlm(table={"He sails.": "그는 항해한다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload({"text": "He sails."}, block=_VALUE_LAYER_BLOCK)
    assert result.ok is True
    assert result.payload["text"] == "그는 항해한다."


def test_localize_uses_string_cache_for_repeated_strings():
    """문자열 단위 캐시 — 이미 번역된 문자열은 LLM 재호출 없음(신규 문자열만 비용)."""
    llm = FixtureLlm(table={"repeat": "반복"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    localizer.localize_payload({"a": "repeat"}, block=_VALUE_LAYER_BLOCK, cache=cache)
    calls_after_first = len(llm.calls)
    localizer.localize_payload({"b": "repeat"}, block=_VALUE_LAYER_BLOCK, cache=cache)  # 캐시 히트
    assert len(llm.calls) == calls_after_first


def test_localize_injects_glossary_terms_into_prompt():
    """등재 용어 글로서리를 프롬프트에 강제 주입(등재 표기 강제)."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    glossary_rows = [glossary("df", "Devil Fruit", display_ko="악마의 열매")]
    localizer.localize_payload(
        {"text": "about Devil Fruit"}, block=_VALUE_LAYER_BLOCK, glossary_rows=glossary_rows
    )
    assert any("Devil Fruit => 악마의 열매" in c for c in llm.calls)


# ── 첫 번역은 원문이 부르는 등재 행만 ──────────────────────────────────
_AOT_TERMS = {
    "Grisha Jaeger": "그리샤 예거",
    "Wall Maria": "월 마리아",
    "Wall Rose": "월 로제",
    "Marley": "마레",
    "Restorationists": "복권파",
    "Long-Distance Enemy Scouting Formation": "장거리 수색 진형",
    "Order of the Walls": "월교",
    "Titans of": "거인의",
    "에르빈 스미스": "엘빈 스미스",
}


@pytest.mark.parametrize(
    ("text", "kept"),
    [
        ("Wall Rose falls.", {"Wall Rose"}),  # 원어 표면이 원문에 있는 행
        ("Dr. Jaeger treats the boy.", {"Grisha Jaeger"}),  # 이름 조각
        ("A Marleyan officer arrives.", {"Marley"}),  # 민족 형용사 꼬리
        ("An Eldian Restorationist is arrested.", {"Restorationists"}),  # 복수형 등재
        ("They adopt the long-distance scouting formation.", {"Long-Distance Enemy Scouting Formation"}),
        ("The Walls stand.", set()),  # 일반어 하나로는 벽 이름 행들을 끌어오지 않는다
    ],
)
def test_first_translation_injects_only_the_entries_the_source_calls(text, kept):
    """등재 맵 전체를 매 콜 싣던 것이 번역 입력의 약 80%였다(진격거 84화 실측). 원문이 부르는 행과
    한국어 교정 행(원어 칸이 한국어)만 남긴다."""
    from pipeline.materialize.localize import glossary_terms_for

    selected = glossary_terms_for(text, _AOT_TERMS)

    assert set(selected) == kept | {"에르빈 스미스"}


def test_the_injected_entries_cover_everything_the_stale_cache_check_demands():
    """캐시 재번역 판정이 「이 원문에는 이 표기가 있어야 한다」고 보는 행은 반드시 실린다 — 안 실리면
    실리지 않은 표기를 요구하며 영원히 다시 번역한다."""
    from gates.name_exposure import present_surfaces
    from pipeline.materialize.localize import glossary_terms_for

    text = "Grisha Jaeger and the Order of the Walls meet beyond Wall Maria and Wall Rose."
    demanded = set(present_surfaces(text, list(_AOT_TERMS), strict=False))

    assert demanded <= set(glossary_terms_for(text, _AOT_TERMS))


def test_a_term_called_only_inside_a_longer_satisfied_term_does_not_stale_the_cache():
    """짧은 등재 표면이 더 긴 등재 표면 안에서만 불렸고 긴 쪽 표기가 번역에 있으면 캐시는 유효하다.

    「Wall→벽」은 「Wall Maria→월 마리아」 안에 들어 있다. 올바른 번역에는 「벽」이 없으니 옛 판정은
    캐시를 영원히 「등재 이전 번역」으로 보고 다시 번역했다(진격거 v1.1.9 — 번역 2,567콜 중 1,124콜이
    같은 잡 안의 바이트 동일 재요청, 한 문장이 50번). 겹쳐 불린 이름(「Commander Erwin」·「Erwin
    Smith」)도 같다.
    """
    rows = [
        glossary("wall", "Wall", display_ko="벽"),
        glossary("wm", "Wall Maria", display_ko="월 마리아"),
        glossary("ce", "Commander Erwin", display_ko="엘빈 단장"),
        glossary("es", "Erwin Smith", display_ko="엘빈 스미스"),
    ]
    cached = {
        "The Titans breach Wall Maria.": "거인들이 월 마리아를 돌파한다.",
        "Commander Erwin Smith leads the charge.": "엘빈 스미스 단장이 돌격을 이끈다.",
        "They guard the Wall.": "그들은 장막을 지킨다.",
    }
    llm = FixtureLlm(default="재번역:")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    for source, ko in cached.items():
        cache.put(source, ko)
    localizer.localize_payload(
        {"a": "The Titans breach Wall Maria.", "b": "Commander Erwin Smith leads the charge."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=rows,
        cache=cache,
    )
    assert llm.calls == []  # 둘 다 캐시 적중
    # 「~인」 민족 표기는 수식어로 옮긴 몸통(「에르디아 역사」)만 있어도 실린 것이다.
    eldian = [glossary("eldian", "Eldian", display_ko="에르디아인")]
    cache.put("According to Eldian history, Ymir rose.", "에르디아 역사에 따르면 유미르가 일어섰다.")
    localizer.localize_payload(
        {"d": "According to Eldian history, Ymir rose."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=eldian,
        cache=cache,
    )
    assert llm.calls == []
    # 짧은 표면이 **따로** 불렸는데 그 표기가 없으면 여전히 등재 이전 번역이다.
    localizer.localize_payload(
        {"c": "They guard the Wall."}, block=_VALUE_LAYER_BLOCK, glossary_rows=rows, cache=cache
    )
    assert len(llm.calls) == 1


def test_a_newly_registered_longer_term_still_stales_a_cache_that_only_has_the_short_one():
    """충족된 짧은 표면이 **요구된 긴 표면 안**에 있으면 가림막이 아니다 — 새로 등재된 「Wall Maria」 앞에서
    「마리아 장벽」 캐시는 등재 이전 번역이다."""
    rows = [
        glossary("wall", "Wall", display_ko="벽"),
        glossary("wm", "Wall Maria", display_ko="월 마리아"),
    ]
    llm = FixtureLlm(default="재번역:")
    cache = TranslationCache()
    cache.put("The Titans breach Wall Maria.", "거인들이 마리아 장벽을 돌파한다.")
    Localizer(llm, model="gemini-3.5-flash").localize_payload(
        {"a": "The Titans breach Wall Maria."}, block=_VALUE_LAYER_BLOCK, glossary_rows=rows, cache=cache
    )
    assert len(llm.calls) == 1


def test_the_demonym_stem_counts_only_at_a_word_end():
    """「~인」 몸통 규칙은 몸통이 낱말 끝에 설 때만이다(「에르디아 역사」·「에르디아의」) — 「지옥의 처형인」
    자리에 「처형자」가 있으면 다른 낱말이라 등재 이전 번역이다."""
    from pipeline.materialize.localize import _notation_in

    assert _notation_in("에르디아인", "에르디아 역사에 따르면")
    assert _notation_in("에르디아인", "에르디아의 왕가")
    assert not _notation_in("지옥의 처형인", "지옥의 처형자 케니")
    assert not _notation_in("신호탄 유인", "신호탄 유도 작전")


def test_a_repair_note_quoting_part_of_a_name_carries_that_row():
    """지적이 이름 일부만 인용해도(「‘유리’를 ‘우리’로」) 그 이름 행이 실린다."""
    from pipeline.materialize.localize import repair_glossary_terms

    terms = {"Uri Reiss": "우리 라이스", "Rod Reiss": "로드 라이스"}
    picked = repair_glossary_terms("Uri was murdered.", ["「유리」 → 두 곳의 ‘유리’를 ‘우리’로 표기."], terms)
    assert set(picked) == {"Uri Reiss"}


def test_repair_translation_carries_the_rows_its_note_names():
    """수리 재번역은 원문이 부르는 행에 **지적문이 부르는 행**을 더해 받는다 — 원문이 다른 이름으로 부른
    등재 표기(「Wall Church」 → 「월교」)도 지적이 그 표기를 적으면 실린다. 무관한 행은 싣지 않는다
    (전체 맵이 「Lord Reiss」→「발트 공」 같은 오역을 불렀다)."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    rows = [
        glossary("ow", "Order of the Walls", display_ko="월교"),
        glossary("wr", "Wall Rose", display_ko="월 로제"),
        glossary("rr", "Rod Reiss", display_ko="로드 레이스"),
    ]
    source = {"text": "Confronting the Wall Church"}

    localizer.localize_payload(source, block=_VALUE_LAYER_BLOCK, glossary_rows=rows)
    first = llm.calls[-1]
    localizer.localize_payload(
        source,
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=rows,
        repair_notes=(("Confronting the Wall Church", "등재 표기 「월교」로 옮긴다"),),
    )
    repair = llm.calls[-1]

    assert "Order of the Walls => 월교" not in first
    assert "Order of the Walls => 월교" in repair
    assert "Wall Rose => 월 로제" not in repair and "Rod Reiss" not in repair


def test_the_judge_sees_only_the_rows_its_view_calls():
    """번역 뷰 심판은 원문·번역본이 부르는 행만 본다 — 원문에 없는 행(「Lord Wald → 발트 공」)을 끌어다
    「Lord Reiss」에 요구하던 틀린 지적이 사라진다. 번역본에 확정 표기(또는 그 첫 어절)가 나온 행과
    두 낱말 원어가 통째로 나온 행(「split personality」)은 남는다."""
    from pipeline.materialize.localize import judge_glossary_terms

    terms = {
        "Lord Wald": "발트 공",
        "Historia Reiss": "히스토리아 레이스",
        "Hardening ability": "경질화 능력",
        "Split Persona": "이중인격",
        "Marley": "마레",
    }
    source = "Historia, the illegitimate daughter of Lord Reiss, shows a severe split personality."
    view = "히스토리아 레이스는 레이스 경의 사생아로, 피부를 경질화할 수 있다."
    picked = judge_glossary_terms(source, view, terms)
    assert set(picked) == {"Historia Reiss", "Hardening ability", "Split Persona"}
    # 세 글자 이름(「Eld」)도 심판 목록에는 그 행을 부른다 — 「에르드」 오기를 「엘드」에 대 볼 근거다.
    eld = judge_glossary_terms("Eld and Petra fall.", "에르드와 페트라가 쓰러진다.", {"Eld Gin": "엘드 진"})
    assert set(eld) == {"Eld Gin"}


def test_localize_protected_names_not_translated():
    """보호 집합(언어별 resolve된 이름)은 번역하지 않는다(이중 처리 방지)."""
    llm = FixtureLlm(default="XX-")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"name": "프리렌", "desc": "elf mage"},
        block=_VALUE_LAYER_BLOCK,
        protected=frozenset({"프리렌"}),
    )
    assert result.payload["name"] == "프리렌"  # 보호 — 미번역
    assert result.payload["desc"] == "XX-elf mage"  # 번역됨


def test_localize_translation_failure_marks_not_ok():
    """: 번역 실패면 ok=False(뷰 draft 유지·폴백 미게시). 실패 문자열은 캐시 미유입."""
    llm = FixtureLlm(fail_on={"untranslatable"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    result = localizer.localize_payload(
        {"text": "untranslatable"}, block=_VALUE_LAYER_BLOCK, cache=cache
    )
    assert result.ok is False
    assert result.failed_sources == ("untranslatable",)
    assert cache.get("untranslatable") is None  # 폴백 영구 캐시 차단(조용한 성공 금지)


def test_localize_skips_structural_strings():
    """구조 문자열은 번역하지 않는다 — 색상·링크 URL은 접두로, 이미지 S3 키는 필드로 판별한다."""
    llm = FixtureLlm(default="X-")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {
            "color": "#7c9fd6",
            "image": "character/42/e1.img",
            "imageMode": "image",
            "youtubeLink": "https://www.youtube.com/results?search_query=a",
        },
        block=_VALUE_LAYER_BLOCK,
    )
    assert result.payload["color"] == "#7c9fd6"
    assert result.payload["image"] == "character/42/e1.img"
    assert result.payload["imageMode"] == "image"  # 열거값 — 번역되면 계약 밖 문자열이 된다.
    assert result.payload["youtubeLink"] == "https://www.youtube.com/results?search_query=a"


def test_localize_translates_prose_that_merely_looks_structural():
    """필드 판별의 반대 방향 — 슬래시가 든 프로즈는 그대로 번역 대상이다(값 모양 추정 금지)."""
    llm = FixtureLlm(table={"전투/추격": "battle/chase"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload({"description": "전투/추격"}, block=_VALUE_LAYER_BLOCK)
    assert result.payload["description"] == "battle/chase"


def test_translation_cache_store_shares_cache_within_namespace():
    """: 같은 네임스페이스면 같은 캐시 — 조립을 가로질러 '신규 문자열만 LLM'이 성립한다."""
    llm = FixtureLlm(table={"shared": "공유"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    store = InMemoryTranslationCacheStore()
    namespace = translation_namespace(lang="ko")
    localizer.localize_payload(
        {"a": "shared"}, block=_VALUE_LAYER_BLOCK, cache=store.cache_for(namespace)
    )
    after_first = len(llm.calls)
    localizer.localize_payload(
        {"b": "shared"}, block=_VALUE_LAYER_BLOCK, cache=store.cache_for(namespace)
    )
    assert len(llm.calls) == after_first
    assert store.cached_strings == 1


def test_translation_cache_namespace_moves_only_with_language_and_generation():
    """무효화 축 = 언어·번역 세대. 모델·프롬프트 버전은 축이 아니다(행이 출처를 기억한다).

    프롬프트를 비용 때문에 손봐도 이미 옮긴 문자열은 그대로 쓰고, 산출을 바꾸려는 변경만 세대를 올려
    전 문자열을 다시 옮긴다. 1세대는 정의 교체 이전의 운영 네임스페이스 문자열 그대로다(행을 옮기지
    않는다).
    """
    base = translation_namespace(lang="ko")
    assert translation_namespace(lang="en") != base
    assert translation_namespace(lang="ko", generation=2) != base
    assert translation_namespace(lang="ko", generation=1) == base
    assert base == "ko|gemini-3.5-flash|67517593c6a07945"


def test_translation_cache_rows_remember_the_recipe_that_made_them():
    """같은 세대 안에서는 제조법이 다른 번역이 섞이므로, 행이 제 출처를 기억한다."""
    store = InMemoryTranslationCacheStore()
    cache = store.cache_for(translation_namespace(lang="ko"), recipe="m1|p1")
    cache.put("hello", "옛 번역")
    assert cache.origin_of("hello") == "m1|p1"
    later = store.cache_for(translation_namespace(lang="ko"), recipe="m2|p2")
    assert later is cache
    assert later.get("hello") == "옛 번역"  # 제조법이 바뀌어도 재사용한다
    later.put("world", "새 번역")
    assert later.origin_of("world") == "m2|p2"
    assert later.origin_of("hello") == "m1|p1"
    cache.evict(["hello"])
    assert cache.origin_of("hello") == ""


def test_translation_cache_store_isolates_other_generation_entries():
    """세대를 올리면 옛 세대 번역이 재사용되지 않는다(산출을 바꾸려는 변경의 반경)."""
    store = InMemoryTranslationCacheStore()
    old = store.cache_for(translation_namespace(lang="ko", generation=1))
    old.put("hello", "옛 번역")
    new = store.cache_for(translation_namespace(lang="ko", generation=2))
    assert new.get("hello") is None


# ── 정본 강제 치환·게시 문체(현지화 정본 규율) ──────────────────────
_HELMEPPO = glossary("21:character:helmeppo", "Helmeppo", display_ko="헤르메포")
_PISTOL = glossary("21:ability:pistol", "Gomu Gomu no Pistol", display_ko="고무고무 피스톨")


def test_localize_forces_registered_notation_onto_translator_output():
    """프롬프트로 등재 표기를 주입해도 호출마다 갈린다 — 산출 위에 결정적 치환을 얹는다."""
    llm = FixtureLlm(table={"Zoro faced Helmeppo.": "조로가 헬메포와 맞섰다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "Zoro faced Helmeppo."}, block=_VALUE_LAYER_BLOCK, glossary_rows=[_HELMEPPO]
    )
    assert result.payload["text"] == "조로가 헤르메포와 맞섰다."
    assert result.canon_fixed == ("헬메포",)


def test_localize_caches_the_translation_before_canonical_substitution():
    """캐시 키는 원문뿐이고 표기 교정은 무효화 축이 아니다 — 치환본을 캐싱하면 옛 표기가 굳는다."""
    llm = FixtureLlm(table={"Helmeppo fled.": "헬메포가 달아났다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    result = localizer.localize_payload(
        {"text": "Helmeppo fled."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=[_HELMEPPO],
        cache=cache,
    )
    assert result.payload["text"] == "헤르메포가 달아났다."
    assert cache.get("Helmeppo fled.") == "헬메포가 달아났다."  # 치환 전 번역본


def test_localize_applies_canon_substitution_to_cache_hits_too():
    """캐시 적중 경로가 치환을 건너뛰면 같은 원문이 뷰마다 다른 표기로 나간다."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put("Helmeppo fled.", "헬메포가 달아났다.")
    result = localizer.localize_payload(
        {"text": "Helmeppo fled."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=[_HELMEPPO],
        cache=cache,
    )
    assert result.payload["text"] == "헤르메포가 달아났다."
    assert llm.calls == []


def test_localize_reports_unconverged_registered_terms_as_a_review_signal():
    """골격이 갈리는 표기(의미역↔음차)는 결정적으로 이을 수 없다 — 근사 치환 대신 신호다."""
    llm = FixtureLlm(table={"He used Gomu Gomu no Pistol.": "그는 고무고무 총을 썼다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "He used Gomu Gomu no Pistol."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=[_PISTOL],
    )
    assert result.payload["text"] == "그는 고무고무 총을 썼다."
    assert result.canon_misses == (("Gomu Gomu no Pistol", "고무고무 피스톨"),)
    assert result.ok is True  # 편집 품질 축 — 게시를 막지 않는다.


def test_localize_reports_colliding_canons_without_choosing_one():
    """골격이 같은 정본이 둘이면 어느 쪽으로 모을지 코드가 정할 수 없다."""
    twin = glossary("21:character:helmefo", "Helmefo", display_ko="헬메포")
    llm = FixtureLlm(table={"a": "조로가 헬메포와 맞섰다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "a"}, block=_VALUE_LAYER_BLOCK, glossary_rows=[_HELMEPPO, twin]
    )
    assert result.payload["text"] == "조로가 헬메포와 맞섰다."
    assert result.canon_ambiguous == ("헤르메포", "헬메포")


def test_localize_flags_polite_style_without_blocking_publication():
    """확정 문체는 평서체 '-다' — 어긴 문장은 검수 신호이고 게이트 차단이 아니다."""
    llm = FixtureLlm(table={"Morgan rules the town.": "모건이 마을을 지배하고 있습니다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "Morgan rules the town."}, block=_VALUE_LAYER_BLOCK
    )
    assert result.style_violations == ("습니다",)
    assert result.ok is True


# ── 산문 위생 채널(구조화 출력) ────────────────────────────────────────
class _RecordingTranslator:
    """번역 응답을 통째로 고정하는 구조화 대역 — 실린 스키마와 원문 반환을 함께 본다."""

    def __init__(self, reply: str) -> None:
        self.reply = reply
        self.schemas: list[object] = []

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose="") -> str:
        self.schemas.append(schema)
        return self.reply


class _ProseOnlyTranslator:
    """산문 채널만 가진 클라이언트 — 번역이 그쪽으로 되돌아가면 AttributeError."""

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        msg = "산문 채널 호출 — localize의 회귀"  # pragma: no cover - 미도달 기대
        raise AssertionError(msg)


def test_localize_forces_the_prose_hygiene_schema_on_every_call():
    """형식을 프롬프트 문면에만 맡기면 실 모델이 본문에 라벨·숙고를 얹는다(실측 2건)."""
    llm = _RecordingTranslator('{"reasoning": "숙고", "text": "그는 항해한다."}')
    localizer = Localizer(llm, model="gemini-3.5-flash")

    localizer.localize_payload({"text": "He sails."}, block=_VALUE_LAYER_BLOCK)

    assert llm.schemas == [PROSE_TEXT_SCHEMA]


def test_localize_publishes_the_text_field_and_drops_the_reasoning():
    """게시본은 `text`뿐이다 — 숙고에 무엇이 담기든 payload에 닿지 않는다.

    reasoning 문면은 실검수 유출 원문 그대로다(후보 나열 → 택1 선언 → 자평).
    """
    leak = 'Answering "이별" (or "각자의 길로" / "헤어짐"). Let\'s go with "이별".'
    llm = _RecordingTranslator(json.dumps({"reasoning": leak, "text": "이별"}, ensure_ascii=False))
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload({"title": "Parting"}, block=_VALUE_LAYER_BLOCK)

    assert result.payload["title"] == "이별"
    assert "각자의 길로" not in result.payload["title"]


def test_a_translation_outside_the_channel_contract_leaves_the_view_in_draft():
    """계약 밖 응답을 본문으로 되돌리면 그것이 곧 산문 채널의 복원이다 — 실패로 끊는다.

    실패 문자열은 캐시에 들어가지 않으므로 다음 물질화가 그 문자열을 다시 집는다.
    """
    llm = _RecordingTranslator('[갱신된 요약]\n그는 항해한다.')
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload({"text": "He sails."}, block=_VALUE_LAYER_BLOCK)

    assert result.ok is False
    assert result.failed_sources == ("He sails.",)
    assert result.payload["text"] == "He sails."  # 원문 유지 — 오염본 게시 없음


def test_localize_on_a_prose_only_client_fails_at_assembly_not_at_the_call():
    """번역 실패는 draft 유지로 흡수되는 정상 경로라, 배선 결손이 그 모양으로 위장된다.

    그래서 경계 확인은 콜이 아니라 생성 시점이다 — 전 문자열 번역 실패와 산문 클라이언트 오배선이
    같은 신호로 보이면 어느 쪽인지 아무도 모른다.
    """
    with pytest.raises(TypeError):
        Localizer(_ProseOnlyTranslator(), model="gemini-3.5-flash")


def test_localize_prompt_carries_the_prose_hygiene_rule_in_english():
    """이 프롬프트에 한국어 문장을 섞으면 번역기에 대상 언어를 지시하는 신호가 된다."""
    assert PROSE_HYGIENE_RULE_EN in LOCALIZE_SYSTEM
    assert "reasoning" in LOCALIZE_SYSTEM


def test_localize_failure_records_why_not_just_that_it_failed():
    """실패 사유(예외 종류·머리말)가 산출에 남는다 — 종전에는 통째로 삼켜졌다.

    실측(진격의 거인 운영 발주): 뷰 500개 중 168개가 번역 실패로 격리됐는데 그것이 한도 초과인지
    스키마 거부인지 파싱 실패인지 로그에도 DB에도 없어, 원인을 시간 분포로 역추론해야 했다. 실패가
    draft 유지로 흡수되는 정상 경로일수록 왜 실패했는지는 남아야 한다.
    """
    llm = FixtureLlm(fail_on={"untranslatable"})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload({"text": "untranslatable"}, block=_VALUE_LAYER_BLOCK)

    assert result.ok is False
    assert len(result.failure_reasons) == 1
    assert result.failure_reasons[0].startswith("RuntimeError: fixture 번역 실패")


def test_localize_failure_reasons_are_deduped_and_reset_between_passes():
    """같은 사유는 한 번만 센다(뷰 하나에 문자열이 여럿) · 패스 경계에서 비운다."""
    llm = FixtureLlm(fail_on={"a", "b"})
    localizer = Localizer(llm, model="gemini-3.5-flash")

    first = localizer.localize_payload({"x": "a", "y": "b"}, block=_VALUE_LAYER_BLOCK)
    assert first.failed_sources == ("a", "b")  # 실패 문자열은 둘
    assert len(first.failure_reasons) == 2  # 사유 문면이 원문을 담아 서로 다르다

    second = localizer.localize_payload({"x": "fine"}, block=_VALUE_LAYER_BLOCK)
    assert second.ok is True
    assert second.failure_reasons == ()  # 앞 패스의 사유가 새어 오지 않는다


class _ScriptedReplies:
    """응답을 차례대로 내는 구조화 대역 — (모델, 용도)를 남긴다. 목록이 바닥나면 콜이 는 회귀다."""

    def __init__(self, *replies: str) -> None:
        self.replies = list(replies)
        self.routes: list[tuple[str, str]] = []
        self.users: list[str] = []

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose="") -> str:
        self.routes.append((model, purpose))
        self.users.append(user)
        return self.replies.pop(0)


_EMPTY_REPLY = json.dumps({"reasoning": "숙고", "text": ""}, ensure_ascii=False)


def test_localize_empty_first_reply_retries_once_and_returns_the_second_translation():
    """빈 본문 하나로 바로 끊으면 문자열 하나가 뷰 전체를 비운다(사카모토 한국어 관계도가 잡마다 무작위로
    비던 실측). 기존 시도 목록의 다음 시도(기본 모델)로 한 번만 더 옮긴다."""
    llm = _ScriptedReplies(_EMPTY_REPLY, json.dumps({"reasoning": "숙고", "text": "그는 항해한다."}))
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload({"text": "He sails."}, block=_VALUE_LAYER_BLOCK)

    assert result.ok is True
    assert result.payload["text"] == "그는 항해한다."
    assert llm.routes == [
        ("gemini-3.5-flash", "materialize:localize"),
        ("gemini-3.5-flash", "materialize:localize"),
    ]


def test_localize_empty_replies_on_every_attempt_fail_with_a_prose_channel_reason():
    """시도가 전부 빈 본문이면 종전처럼 실패다 — 다만 왜인지가 사유에 남는다(종전에는 사유 없이 끊겼다)."""
    llm = _ScriptedReplies(_EMPTY_REPLY, _EMPTY_REPLY)
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload({"text": "He sails."}, block=_VALUE_LAYER_BLOCK)

    assert result.ok is False
    assert result.failed_sources == ("He sails.",)
    assert result.payload["text"] == "He sails."  # 원문 유지 — 빈 본문 게시 없음
    assert len(llm.routes) == 2  # 콜은 한 번만 는다
    assert len(result.failure_reasons) >= 1
    assert all(reason.startswith("ProseChannelViolation") for reason in result.failure_reasons)


# ── 빈 응답 뒤 재시도는 원문이 번역 대상이라고 밝힌다 ─────────────────────
# 사카모토 데이즈 관계도 소제목 원문이 「Current target」 두 낱말이었다. 프롬프트 끝이 그 한 줄이 되자 경량·
# 수리 티어 모두 「[text]에 라벨만 있고 옮길 본문이 없다」며 text를 비웠고, 같은 프롬프트로 다시 보낸 시도도
# 같은 이유로 비어 한국어 관계도가 통째로 비었다.
_SHORT_HEADING = "Current target"


def _reply(text: str) -> str:
    return json.dumps({"reasoning": "숙고", "text": text}, ensure_ascii=False)


def test_localize_empty_reply_retry_states_the_source_is_the_text_and_succeeds():
    """빈 응답 뒤의 재시도에는 원문 안내가 원문 줄 바로 앞에 실리고, 나머지 문면은 첫 시도와 같다."""
    from llm.prompts_materialize import LOCALIZE_EMPTY_RETRY_NOTE

    llm = _ScriptedReplies(_EMPTY_REPLY, _reply("현재 표적"))
    localizer = Localizer(llm, model="claude-haiku-5-5")
    cache = TranslationCache()

    result = localizer.localize_payload({"text": _SHORT_HEADING}, block=_VALUE_LAYER_BLOCK, cache=cache)

    assert result.ok is True
    assert result.payload["text"] == "현재 표적"
    assert cache.get(_SHORT_HEADING) == "현재 표적"
    first, retry = llm.users
    assert LOCALIZE_EMPTY_RETRY_NOTE not in first
    first_lines = first.split("\n")
    assert retry.split("\n") == [*first_lines[:-1], LOCALIZE_EMPTY_RETRY_NOTE, first_lines[-1]]
    assert retry.endswith(f"\n[text] {_SHORT_HEADING}")
    # 재시도 경로(기본 모델·같은 용도)는 종전 그대로다.
    assert llm.routes == [
        ("claude-haiku-5-5", "materialize:localize"),
        ("claude-haiku-5-5", "materialize:localize"),
    ]


def test_localize_foreign_script_retry_prompt_carries_no_empty_retry_note():
    """섞임 재시도는 같은 프롬프트로 다시 뽑는다 — 빈 응답 안내는 섞임 재시도 콜에 실리지 않는다."""
    from llm.prompts_materialize import LOCALIZE_EMPTY_RETRY_NOTE

    llm = _ScriptedReplies(_reply("আট층 eighth"), _reply("8층"))
    localizer = Localizer(llm, model="gemini-3.5-flash")

    result = localizer.localize_payload({"text": "eighth floor"}, block=_VALUE_LAYER_BLOCK)

    assert result.ok is True and result.payload["text"] == "8층"
    first, retry = llm.users
    assert first == retry == "[text] eighth floor"
    assert all(LOCALIZE_EMPTY_RETRY_NOTE not in user for user in llm.users)


def test_localize_empty_replies_on_every_attempt_fail_after_the_noted_retry():
    """안내를 실은 재시도도 비면 종전처럼 실패다 — 원문 유지·사유 기록·캐시 미기록, 콜은 한 번만 는다."""
    from llm.prompts_materialize import LOCALIZE_EMPTY_RETRY_NOTE

    llm = _ScriptedReplies(_EMPTY_REPLY, _EMPTY_REPLY)
    localizer = Localizer(llm, model="claude-haiku-5-5")
    cache = TranslationCache()

    result = localizer.localize_payload({"text": _SHORT_HEADING}, block=_VALUE_LAYER_BLOCK, cache=cache)

    assert result.ok is False
    assert result.failed_sources == (_SHORT_HEADING,)
    assert result.payload["text"] == _SHORT_HEADING
    assert len(result.failure_reasons) == 1  # 두 시도의 사유가 같아 한 번만 센다
    assert result.failure_reasons[0].startswith("ProseChannelViolation")
    assert cache.get(_SHORT_HEADING) is None
    assert len(llm.users) == 2
    assert LOCALIZE_EMPTY_RETRY_NOTE not in llm.users[0]
    assert LOCALIZE_EMPTY_RETRY_NOTE in llm.users[1]


def test_empty_retry_note_is_english_and_leaves_the_text_marker_to_the_source_line():
    """안내는 영문이다(한국어 문장은 대상 언어 신호로 읽힌다). `[text] ` 표지를 품지 않아 원문 줄이 그 표지의
    첫 등장으로 남는다 — 원문을 표지로 잘라 읽는 쪽이 안내를 원문으로 오인하지 않는다."""
    import re

    from llm.prompts_materialize import LOCALIZE_EMPTY_RETRY_NOTE, localize_user_prompt

    assert re.search(r"[가-힣]", LOCALIZE_EMPTY_RETRY_NOTE) is None
    assert "[text] " not in LOCALIZE_EMPTY_RETRY_NOTE
    user = localize_user_prompt(_SHORT_HEADING, {}, empty_retry=True)
    assert user.split("[text] ", 1)[-1] == _SHORT_HEADING
    assert localize_user_prompt(_SHORT_HEADING, {}) == "[text] Current target"


def test_a_parallel_pass_does_not_steal_the_repair_notes_of_a_running_pass():
    """번역기 객체는 노드당 하나인데 유닛은 스레드로 병렬 제출된다 — 패스 값을 객체에 얹으면
    옆 패스가 끝나며 지워 간다.

    실측: 수리 라운드의 번역 15콜 중 2콜이 지적 없이 경량 모델로 나갔고, 그중 하나가 회차요약
    2화의 「모리오카역 복수 주체」 지적이었다. 지적을 못 받은 재번역이 같은 오역을 그대로 돌려
    줬고 그 뷰는 정체로 끝났다.

    두 스레드를 실제로 엇물려 재현한다: A가 첫 문자열을 번역하는 중에 멈추고, B가 패스를 통째로
    돌아 끝낸 뒤, A가 재개해 둘째 문자열을 번역한다. A의 둘째 콜에 지적이 살아 있어야 한다.
    """
    import threading

    a_paused = threading.Event()
    b_done = threading.Event()
    waits: list[bool] = []
    prompts: list[str] = []
    lock = threading.Lock()

    class _Interleaving:
        def complete_structured(self, *, user, **_kw):
            with lock:
                prompts.append(user)
            if "첫문장" in user:
                a_paused.set()
                # 시간 제한 대기 — 예외를 던지면 번역 실패로 흡수돼 단정이 엉뚱한 데서 깨진다.
                waits.append(b_done.wait(timeout=5.0))
            return json.dumps({"reasoning": "r", "text": "옮김"})

    localizer = Localizer(_Interleaving(), model="gemini-3.5-flash")  # 노드당 하나 — 공유된다.
    result_a: list = []

    def _pass_a():
        result_a.append(
            localizer.localize_payload(
                {"a": "첫문장", "b": "둘째문장"},
                block=_VALUE_LAYER_BLOCK,
                repair_notes=[("첫문장", "첫 지적"), ("둘째문장", "둘째 지적")],
            )
        )

    thread_a = threading.Thread(target=_pass_a)
    thread_a.start()
    started = a_paused.wait(timeout=5.0)

    # B는 지적 없는 통상 패스다 — 종전 코드에서는 이 패스가 끝나며 A의 지적을 비웠다.
    localizer.localize_payload({"c": "남의문장"}, block=_VALUE_LAYER_BLOCK)
    b_done.set()
    thread_a.join(timeout=5.0)

    assert started is True  # A가 실제로 첫 콜 안에서 멈췄다
    assert waits == [True]  # 시간 초과가 아니라 B 완료로 풀렸다
    assert thread_a.is_alive() is False
    assert [r.ok for r in result_a] == [True]

    second = next(p for p in prompts if "둘째문장" in p)
    assert "둘째 지적" in second


def test_a_cache_hit_is_retranslated_when_the_registered_notation_never_reached_it():
    """등재가 바뀌어도 같은 원문은 캐시 적중으로 등재 이전 번역을 그대로 다시 실었다.

    캐시 키는 원문 문자열뿐이고 무효화 축은 언어·모델·프롬프트 버전이라 글로서리가 없다. 그래서
    어드민이 표기를 등재해도 이미 번역된 문장은 영영 안 바뀐다 — 뷰를 다시 만들어도 본문이 그대로인
    자리가 이것이다. 음차 골격이 갈리는 표기(「교장」과 「학장」)는 결정적 치환도 못 이어 준다.
    """
    llm = FixtureLlm(table={"Principal Yaga arrives.": "야가 학장이 도착한다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put("Principal Yaga arrives.", "야가 교장이 도착한다.")  # 등재 이전 번역

    result = localizer.localize_payload(
        {"text": "Principal Yaga arrives."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=[glossary("42:term:principal", "Principal", display_ko="학장")],
        cache=cache,
    )

    assert result.payload["text"] == "야가 학장이 도착한다."
    assert llm.calls  # 캐시를 지나쳐 실제로 다시 옮겼다


def test_a_cache_hit_the_deterministic_substitution_can_fix_is_not_retranslated():
    """골격이 같은 표기는 치환이 이미 고친다 — 그 자리를 재번역으로 열면 캐시가 값을 잃는다."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put("Helmeppo fled.", "헬메포가 달아났다.")

    result = localizer.localize_payload(
        {"text": "Helmeppo fled."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=[_HELMEPPO],
        cache=cache,
    )

    assert result.payload["text"] == "헤르메포가 달아났다."
    assert llm.calls == []


def test_a_withdrawn_notation_left_in_the_cache_is_translated_again_as_plain_prose():
    """등재를 무르는 뜻은 「그 표면을 일반 번역으로 돌려보내라」다 — 이미 옮겨진 문장에도 닿아야 한다.

    물린 행은 주입·교체·마스킹 어느 채널에도 안 올라 앞으로 만들어질 문장에는 그 표기가 안 실린다.
    그런데 캐시 키가 원문 문자열뿐이라 이미 번역된 문장은 등재가 사라진 사실을 알 길이 없어 그대로
    다시 실렸다. 고유명사가 아닌 것을 고유명사로 잡은 등재를 회수하는 갈래가 이 자리다.
    """
    llm = FixtureLlm(table={"A girl watches.": "한 소녀가 지켜본다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put("A girl watches.", "어 걸이 지켜본다.")  # 등재 시절 번역

    result = localizer.localize_payload(
        {"text": "A girl watches."},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset({("A girl", "어 걸")}),
    )

    assert result.payload["text"] == "한 소녀가 지켜본다."
    assert llm.calls


def test_a_cache_hit_untouched_by_any_withdrawal_is_reused():
    """무른 표기가 안 든 문장까지 다시 옮기면 회수 하나가 그 언어를 통째로 재번역시킨다."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put("He sails.", "그는 항해한다.")

    result = localizer.localize_payload(
        {"text": "He sails."},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset({("A girl", "어 걸")}),
    )

    assert result.payload["text"] == "그는 항해한다."
    assert llm.calls == []


_DIVISION = ("Division", "과")
_CITY = ("City", "시")
_CLASS = ("Class", "급")


@pytest.mark.parametrize(
    ("source", "cached", "withdrawn"),
    [
        # 조사 「과」 — 원문이 무른 원어를 안 부른다.
        ("Denji fought the devils and the fiends.", "덴지는 악마들과 마인들과 싸웠다.", {_DIVISION}),
        ("The battle begins.", "전투가 시작된다.", {_CITY}),
        ("Her rank rose.", "그녀의 등급이 올랐다.", {_CLASS}),
        # 원문이 원어를 불러도 표기가 낱말의 한 음절로 든 자리 — 일반 번역도 그렇게 옮긴다.
        ("Public Safety Division 4 waits.", "공안 4과가 기다린다.", {_DIVISION}),
        ("City Z was attacked.", "Z시가 공격받았다.", {_CITY}),
        ("An S-Class hero arrived.", "S급 히어로가 도착했다.", {_CLASS}),
    ],
    ids=[
        "particle-gwa",
        "sijak",
        "deunggeup",
        "digit-glued-4gwa",
        "latin-glued-z-si",
        "latin-glued-s-geup",
    ],
)
def test_a_withdrawn_one_syllable_notation_that_is_not_a_name_in_the_cache_is_reused(
    source, cached, withdrawn
):
    """무른 한 글자 표기가 조사·보통 낱말·셈말 접미로 든 캐시 문장은 다시 옮기지 않는다.

    문자열 포함으로 보던 동안 「Division → 과」 철회 하나가 조사 「과」가 든 문장을 전부 다시 옮겼고
    (체인소 맨 반영 잡 번역 714콜), 다시 옮긴 번역에도 조사는 또 있어 뷰를 다시 만들 때마다 되풀이됐다.
    라틴 글자·숫자에 붙은 자리(「Z시」·「S급」·「4과」)는 원문이 그 원어를 불러도 일반 번역이 내는 꼴이라
    다시 옮겨도 같은 글자가 돌아온다 — 이름 꼴로 보지 않는다.
    """
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put(source, cached)

    result = localizer.localize_payload(
        {"text": source},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset(withdrawn),
    )

    assert result.payload["text"] == cached
    assert llm.calls == []


@pytest.mark.parametrize(
    ("source", "cached", "fresh", "withdrawn"),
    [
        ("Division 4 arrived.", "과 4가 도착했다.", "4과가 도착했다.", {_DIVISION}),
        ("City Z was attacked.", "시 Z가 공격받았다.", "Z시가 공격받았다.", {_CITY}),
    ],
    ids=["division-4-as-gwa-4", "city-z-as-si-z"],
)
def test_a_withdrawn_notation_standing_as_the_name_the_source_calls_is_translated_again(
    source, cached, fresh, withdrawn
):
    """원문이 무른 원어를 부르고 캐시가 그 표기를 홀로 선 이름으로 실은 문장 — 등재 시절 번역이다."""
    llm = FixtureLlm(table={source: fresh})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put(source, cached)

    result = localizer.localize_payload(
        {"text": source},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset(withdrawn),
    )

    assert result.payload["text"] == fresh
    assert len(llm.calls) == 1


@pytest.mark.parametrize(
    ("source", "cached", "stale"),
    [
        # 「과」는 홀로 섰지만 원문이 부른 것은 City다 — 「시」는 「Z시의」 안이라 이름 꼴이 아니다.
        ("The chief of City Z spoke.", "Z시의 과 과장이 말했다.", False),
        ("Division 4 met in City Z.", "과 4가 Z시에서 만났다.", True),
    ],
    ids=["gwa-standing-but-only-city-called", "division-called-and-gwa-standing"],
)
def test_each_withdrawn_row_is_judged_against_its_own_source_surface(source, cached, stale):
    """철회 행이 여럿이면 표기와 원어를 행마다 짝지어 본다 — 한 행의 표기와 다른 행의 원어가 엮이지 않는다."""
    llm = FixtureLlm(default="새 번역")
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put(source, cached)

    localizer.localize_payload(
        {"text": source},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset({_DIVISION, _CITY}),
    )

    assert bool(llm.calls) is stale


def test_a_withdrawn_full_name_left_where_the_source_called_only_part_of_it_is_translated_again():
    """등재 시절 번역 콜은 원문이 이름 조각만 불러도 그 행을 실었다 — 철회 판정도 같은 기준으로 본다.

    「Yuji」만 부른 원문이 「이타도리 유지」로 굳은 캐시 문장을, 원어 전체(「Yuji Itadori」)가 원문에 없다는
    이유로 다시 쓰면 철회한 표기가 게시본에 남는다.
    """
    source = "Yuji swallows the finger."
    llm = FixtureLlm(table={source: "유지는 손가락을 삼켰다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    cache.put(source, "이타도리 유지는 손가락을 삼켰다.")

    result = localizer.localize_payload(
        {"text": source},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        withdrawn_notations=frozenset({("Yuji Itadori", "이타도리 유지")}),
    )

    assert result.payload["text"] == "유지는 손가락을 삼켰다."
    assert len(llm.calls) == 1


# ── 문단 보존 — 원어 뷰가 나눈 문단을 번역이 지운다(실측 6건 중 3건) ──────────────────
class _ParagraphLlm(FixtureLlm):
    """문단을 합쳐 내는 번역기 — `fix_on_note`면 문단 노트가 실린 재호출에서만 문단을 지킨다."""

    def __init__(self, *, fix_on_note: bool) -> None:
        super().__init__(default="")
        self.fix_on_note = fix_on_note

    def complete_structured(
        self, *, model: str, system: str, user: str, schema, purpose: str = ""
    ) -> str:
        self.calls.append(user)
        source = user.split("[text] ", 1)[-1]
        paragraphs = [p for p in source.split("\n\n") if p.strip()]
        if len(paragraphs) > 1 and not (self.fix_on_note and "[paragraphs]" in user):
            return self._envelope(" ".join(f"{p}-ko" for p in paragraphs))  # 한 문단으로 합친 산출
        return self._envelope("\n\n".join(f"{p}-ko" for p in paragraphs))


def test_localize_falls_back_to_translating_each_paragraph_when_the_retry_still_merges() -> None:
    """재호출도 합치면 문단별로 옮겨 잇는다 — 화면은 항상 원문과 같은 문단 수다."""
    llm = _ParagraphLlm(fix_on_note=False)
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload({"text": "A.\n\nB.\n\nC."}, block=_VALUE_LAYER_BLOCK)
    assert result.ok is True
    assert result.payload["text"] == "A.-ko\n\nB.-ko\n\nC.-ko"
    assert result.paragraph_repairs == 1
    assert len(llm.calls) == 2 + 3  # 첫 콜 + 재호출 + 문단 3개


def test_localize_does_not_check_paragraphs_of_a_single_paragraph_text() -> None:
    llm = _ParagraphLlm(fix_on_note=False)
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload({"text": "Only one."}, block=_VALUE_LAYER_BLOCK)
    assert result.payload["text"] == "Only one.-ko"
    assert result.paragraph_repairs == 0
    assert len(llm.calls) == 1


def test_localize_caches_the_paragraph_repaired_translation() -> None:
    """수리된 번역본이 캐시에 앉는다 — 다음 뷰의 같은 원문은 콜 0."""
    llm = _ParagraphLlm(fix_on_note=True)
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()
    localizer.localize_payload({"a": "X.\n\nY."}, block=_VALUE_LAYER_BLOCK, cache=cache)
    calls = len(llm.calls)
    again = localizer.localize_payload({"b": "X.\n\nY."}, block=_VALUE_LAYER_BLOCK, cache=cache)
    assert again.payload["b"] == "X.-ko\n\nY.-ko"
    assert len(llm.calls) == calls


# ── 원문에 없는 외국 문자 ────────────────────────────────────────────
@pytest.mark.parametrize(
    ("text", "source", "runs"),
    [
        # 운영 실측 — 수리 재번역이 섞은 낱말(벵골어 「8」·힌디어 「정기적으로」·「다가오는」)
        ("영원의 악마에게 আট층에 갇힌 가운데", "trapped on the eighth floor", ("আট",)),
        ("보호하기 위해 नियमित적으로 기억을 지웠다", "regularly wiped her memory", ("नियमित",)),
        ("판별할 आगामी 임무를 위해", "for an upcoming mission", ("आगामी",)),
        ("말馬을 전달하려", "delivering horses", ("馬",)),  # 괄호 없는 한자는 병기가 아니다
        ("(馬)을 전달하려", "delivering horses", ("馬",)),  # 한글 뒤가 아니면 병기가 아니다
        ("말(うま)을 전달하려", "delivering horses", ("うま",)),  # 괄호 속 가나는 병기가 아니다
        ("그녀는 さようなら라고 말했다", "she said goodbye", ("さようなら",)),
        ("다\u0981음", "then", ("\u0981",)),  # 한글 음절에 홀로 붙은 벵골 결합 부호(찬드라빈두)
    ],
)
def test_a_script_the_source_lacks_is_flagged(text, source, runs) -> None:
    from pipeline.materialize.localize_canon import foreign_script_runs

    assert foreign_script_runs(text, source) == runs


@pytest.mark.parametrize(
    ("text", "source"),
    [
        ("요코의 곡 残酷な天使のテーゼ", "Yoko sings 残酷な天使のテーゼ"),  # 원문이 품은 곡명
        ("α 입자를 쏜다", "fires an α particle"),  # 원문이 품은 그리스 문자
        ("나이브한 카페 Zoë", "a naïve café, Zoë"),  # 라틴 발음 구별 부호
        ("Ｘ의 악마", "the X Devil"),  # 전각 라틴
        ("1ª 라운드 ① 「결전」 Ⅱ부 ★ 8화", "round 1, part II, episode 8"),  # 서수·원문자·로마 숫자·기호
        ("xⁿ과 𝐀 등급", "x to the n, grade A"),  # 위첨자·수학 굵은 라틴은 NFKC로 라틴
        ("か\u3099를 부른다", "sings が"),  # 조합형 가나는 완성형으로 접혀 원문과 대조된다
        ("카페\u0301 😀\ufe0f", "cafe"),  # 라틴 결합 부호·이모지 변형 선택자
        ("초상화 속 고(故) 빌트와 닮았다", "resembles the late Wirt"),  # 한자 병기(운영 프리렌 15화)
        ("피난민에게 말(馬)을 전달하려", "delivering horses"),  # 한자 병기
        ("고（故） 빌트", "the late Wirt"),  # 전각 괄호도 NFKC로 접혀 병기
    ],
)
def test_scripts_a_korean_page_may_carry_are_not_flagged(text, source) -> None:
    from pipeline.materialize.localize_canon import foreign_script_runs

    assert foreign_script_runs(text, source) == ()


class _ScriptLeakingLlm(FixtureLlm):
    """`leaky` 모델은 원문에 없는 벵골 숫자를 섞고, 나머지 모델은 멀쩡히 옮긴다 — (모델, 용도)를 남긴다."""

    def __init__(self, *, leaky: set[str]) -> None:
        super().__init__()
        self.leaky = leaky
        self.routes: list[tuple[str, str]] = []

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls.append(user)
        self.routes.append((model, purpose))
        prefix = "আট층 " if model in self.leaky else "8층 "
        return self._envelope(prefix + user.split("[text] ", 1)[-1])


def test_a_repair_translation_that_mixes_in_a_foreign_script_is_redone_on_the_generation_tier() -> None:
    """섞는 쪽은 수리 티어였고 같은 문장은 다시 시켜도 같은 낱말을 섞었다 — 경량 티어로 다시 옮긴다.

    프롬프트는 그대로 싣는다(지적 포함). 문구를 늘리지 않아야 번역 축 제조법이 안 바뀐다.
    """
    llm = _ScriptLeakingLlm(leaky={"repair-tier"})
    localizer = Localizer(llm, model="gemini-3.5-flash", repair_model="repair-tier")

    result = localizer.localize_payload(
        {"text": "on the eighth floor"},
        block=_VALUE_LAYER_BLOCK,
        repair_notes=[("eighth floor", "「코드」 → 「줄」로 옮겨야 한다.")],
    )

    assert result.ok is True
    assert result.payload["text"] == "8층 on the eighth floor"
    assert llm.routes == [
        ("repair-tier", "materialize:repair-localize"),
        ("gemini-3.5-flash", "materialize:localize"),
    ]
    assert llm.calls[0] == llm.calls[1]  # 같은 프롬프트(지적 포함)


def test_a_first_translation_that_mixes_in_a_foreign_script_is_resampled_and_the_clean_one_cached() -> None:
    class _OnceLeaky(_ScriptLeakingLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.leaky = {model} if not self.routes else set()
            return super().complete_structured(
                model=model, system=system, user=user, schema=schema, purpose=purpose
            )

    llm = _OnceLeaky(leaky=set())
    localizer = Localizer(llm, model="gemini-3.5-flash")
    cache = TranslationCache()

    result = localizer.localize_payload({"text": "eighth"}, block=_VALUE_LAYER_BLOCK, cache=cache)

    assert result.payload["text"] == "8층 eighth"
    assert cache.get("eighth") == "8층 eighth"
    assert len(llm.routes) == 2


def test_a_translation_that_keeps_mixing_in_a_foreign_script_is_kept_as_is_but_never_cached() -> None:
    """한 번 다시 옮기고도 섞이면 그대로 쓴다 — 낱말 하나로 뷰를 격리하거나 가리는 것은 과하다. 캐시에는
    안 넣는다(다른 뷰로 번지지 않고, 이 뷰가 다음 조립에서 다시 옮긴다). 수리 라운드면 그 수리가 반려되고,
    게시될 판에 남으면 검수 지적이 선다(`test_translate_view`).
    """
    llm = _ScriptLeakingLlm(leaky={"repair-tier", "gemini-3.5-flash"})
    localizer = Localizer(llm, model="gemini-3.5-flash", repair_model="repair-tier")
    cache = TranslationCache()

    result = localizer.localize_payload(
        {"text": "eighth"},
        block=_VALUE_LAYER_BLOCK,
        cache=cache,
        repair_notes=[("eighth", "지적")],
    )

    assert result.ok is True and result.failure_reasons == ()
    assert result.payload["text"] == "আট층 eighth"
    assert cache.get("eighth") is None
    assert [model for model, _ in llm.routes] == ["repair-tier", "gemini-3.5-flash"]


def test_a_retry_that_raises_keeps_the_translation_in_hand_and_why() -> None:
    """섞임 때문에 다시 옮기던 콜이 예외로 끝나면(시간 초과 등) 손에 든 번역을 그대로 쓴다 — 버리면 낱말
    하나로 뷰가 번역 실패로 격리된다. 왜 다시 옮겼는지와 예외가 사유에 남는다."""

    class _LeakThenTimeout(_ScriptLeakingLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            if self.routes:
                self.routes.append((model, purpose))
                msg = "read timed out"
                raise TimeoutError(msg)
            return super().complete_structured(
                model=model, system=system, user=user, schema=schema, purpose=purpose
            )

    llm = _LeakThenTimeout(leaky={"gemini-3.5-flash"})
    result = Localizer(llm, model="gemini-3.5-flash").localize_payload(
        {"text": "eighth"}, block=_VALUE_LAYER_BLOCK
    )

    assert result.ok is True and result.payload["text"] == "আট층 eighth"
    assert result.failure_reasons == ("ForeignScriptError: আট", "TimeoutError: read timed out")


def test_a_retry_that_comes_back_empty_keeps_the_translation_in_hand() -> None:
    """섞임 때문에 다시 옮기던 콜이 빈 본문을 돌려줘도 손에 든 번역을 쓴다(예외 갈래와 같은 거동) —
    버리면 빈 응답 하나로 그 문자열이 번역 실패가 된다."""

    class _LeakThenEmpty(_ScriptLeakingLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            if self.routes:
                self.routes.append((model, purpose))
                return _EMPTY_REPLY
            return super().complete_structured(
                model=model, system=system, user=user, schema=schema, purpose=purpose
            )

    llm = _LeakThenEmpty(leaky={"gemini-3.5-flash"})
    result = Localizer(llm, model="gemini-3.5-flash").localize_payload(
        {"text": "eighth"}, block=_VALUE_LAYER_BLOCK
    )

    assert result.ok is True and result.payload["text"] == "আট층 eighth"
    assert len(llm.routes) == 2


def test_a_script_a_reviewer_instruction_asks_for_is_kept() -> None:
    """검수자 지침은 번역에 그대로 실으라고 준 문자열이다 — 원제 병기를 요청하면 그 글자를 허용한다.
    (심판 지적은 허용하지 않는다: 「말(馬)」은 지적이 적은 한자를 수리가 베낀 것이었다.)"""
    llm = FixtureLlm(table={"Yoko sings Gurenge.": "요코가 홍련화(紅蓮華)를 부른다."})
    localizer = Localizer(llm, model="gemini-3.5-flash", repair_model="repair-tier")

    result = localizer.localize_payload(
        {"text": "Yoko sings Gurenge."},
        block=_VALUE_LAYER_BLOCK,
        instruction="곡명은 원제 紅蓮華를 병기해 주세요",
    )

    assert result.ok is True
    assert result.payload["text"] == "요코가 홍련화(紅蓮華)를 부른다."
    assert len(llm.calls) == 1


def test_a_script_the_source_or_a_registered_notation_carries_is_translated_once() -> None:
    llm = FixtureLlm(
        table={
            "Yoko sings 紅蓮華.": "요코가 紅蓮華를 부른다.",
            "Sukuna laughs.": "료멘 스쿠나(両面宿儺)가 웃는다.",
        }
    )
    localizer = Localizer(llm, model="gemini-3.5-flash")
    rows = [glossary("sk", "Sukuna", display_ko="료멘 스쿠나(両面宿儺)")]

    result = localizer.localize_payload(
        {"a": "Yoko sings 紅蓮華.", "b": "Sukuna laughs."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=rows,
    )

    assert result.ok is True
    assert result.payload == {"a": "요코가 紅蓮華를 부른다.", "b": "료멘 스쿠나(両面宿儺)가 웃는다."}
    assert len(llm.calls) == 2


# ── 이름 행은 이름 꼴 등장만 그 이름을 부른다 ────────────────────────────
# 체인소 맨 반영 잡: 인물 「Power → 파워」가 소문자 power에 걸려 「humans who crave power」가
# 「파워를 갈망하는 인간」으로 옮겨졌고, 「힘」으로 맞게 옮긴 캐시 번역은 표기가 없다며 볼 때마다
# 다시 번역됐다.
_NAME_ROWS = [
    glossary("4:character:power", "Power", display_ko="파워"),
    glossary("4:character:beam", "Beam", display_ko="빔"),
    # 인물 종류 엔티티지만 인물 칸이 거짓인 행(의미역으로 표기를 정한 별칭 인물)도 이름 행이다.
    glossary("4:character:katana-man", "Katana Man", display_ko="사무라이 소드", is_person=False),
    # 음차한 **용어** 행은 이름 행이 아니다 — 보통명사 원어가 소문자로 나와도 주입을 잃지 않는다.
    glossary("10:term:hunter", "Hunter", display_ko="헌터", is_person=False, match_stage="transliteration"),
    glossary("4:term:devil-fruit", "Devil Fruit", display_ko="악마의 열매", is_person=False),
]


def _name_terms():
    from pipeline.materialize.localize import glossary_injection_terms, name_form_surfaces

    return glossary_injection_terms(_NAME_ROWS), name_form_surfaces(_NAME_ROWS)


def test_name_form_surfaces_person_or_character_rows_only_includes_names_not_transliterated_terms():
    """이름 꼴 조건은 인물 행과 인물 종류 엔티티 행에만 건다 — 표기 단계(음차)로 가르면 「Hunter → 헌터」 같은
    용어가 「an E-rank hunter」에서 주입을 잃는다."""
    _, names = _name_terms()

    assert names == {"Power", "Beam", "Katana Man"}


@pytest.mark.parametrize(
    ("text", "power_kept"),
    [
        ("Humans who crave power gather.", False),
        ("He has the power to heal.", False),
        ("A power-hungry devil.", False),
        ("Power's blood spills.", True),
        ("POWER ATTACKS.", True),
        ("Power grins at Denji.", True),
        ("Denji and Power fight.", True),
        ("portrait 3:character:power.ab12.img", True),
    ],
    ids=[
        "crave-power",
        "the-power-to",
        "power-hungry",
        "possessive",
        "all-caps",
        "sentence-start",
        "mid-name",
        "machine-key",
    ],
)
def test_glossary_terms_for_name_row_lowercase_common_noun_is_not_injected(text, power_kept):
    """번역 입력 선별은 이름 행을 이름 꼴(대문자 시작·소유격·전부 대문자·기계 키)로 부를 때만 싣는다."""
    from pipeline.materialize.localize import glossary_terms_for

    terms, names = _name_terms()

    assert ("Power" in glossary_terms_for(text, terms, names)) is power_kept


def test_glossary_terms_for_term_row_lowercase_still_injected_while_name_rows_drop():
    """용어 행은 종전 규칙 그대로 — 소문자 등장도 부른 것이다(「an E-rank hunter」 → 「Hunter → 헌터」)."""
    from pipeline.materialize.localize import glossary_terms_for

    terms, names = _name_terms()
    picked = glossary_terms_for("an E-rank hunter swings a beam of light at his katana", terms, names)

    assert set(picked) == {"Hunter"}
    # 이름 집합을 안 넘기면 종전 선별 그대로다(호출부가 넘겨야 바뀐다).
    legacy = glossary_terms_for("an E-rank hunter, a beam, katana man", terms)
    assert {"Hunter", "Beam", "Katana Man"} <= set(legacy)


@pytest.mark.parametrize(
    "text",
    [
        "Humans who crave power gather.",
        "Power's blood and a beam of light.",
        "Denji, Power and Beam face the Katana Man.",
        "An E-rank hunter finds a Devil Fruit and the power of a beam.",
        "portrait 3:character:power.ab12.img",
    ],
    ids=["lower-only", "possessive-and-lower", "all-cased", "term-and-lower-names", "machine-key"],
)
def test_stale_check_demands_only_what_glossary_terms_for_injects_with_names(text):
    """「주입 ⊇ 요구」 — 캐시 재번역 판정이 표기를 요구하는 행은 이름 꼴 기준에서도 반드시 실린다. 어긋나면
    실리지 않은 표기를 요구하며 영원히 다시 번역한다(이름 집합을 한쪽에만 넘기면 깨진다)."""
    from pipeline.materialize.localize import _stale_against_glossary, glossary_terms_for

    terms, names = _name_terms()
    injected = set(glossary_terms_for(text, terms, names))
    demanded = {
        surface
        for surface, ko in terms.items()
        if _stale_against_glossary(text, "", {surface: ko}, names=names)
    }

    assert demanded <= injected


def test_stale_check_span_comparison_reads_key_slug_surname_as_name_form():
    """구간 비교도 이름 꼴 판정용 원문에서 받는다 — 키 슬러그 둘째 낱말(megumi-fushiguro의 fushiguro)은
    이름 꼴로 쳐서 요구된다. 구간을 원문에서 받으면 소문자 슬러그가 대문자 조건에 걸려 요구가 사라진다."""
    from pipeline.materialize.localize import _stale_against_glossary

    assert _stale_against_glossary(
        "8:character:megumi-fushiguro", "메구미", {"Fushiguro": "후시구로"}, names={"Fushiguro"}
    )


def test_stale_check_correct_common_noun_translation_is_reused_not_retranslated():
    """「힘」으로 맞게 옮긴 소문자 power 캐시는 재사용된다 — 종전엔 표기 「파워」가 없다며 볼 때마다 다시
    옮겨 틀린 「파워」만 캐시에 굳었다(한 문장이 한 잡에서 18번). 원문이 인물을 부르면 여전히 등재 이전
    번역이다."""
    llm = FixtureLlm(default="재번역:")
    cache = TranslationCache()
    cache.put("It has the power to heal.", "회복하는 힘을 지녔다.")
    cache.put("Power heals Denji.", "그녀가 덴지를 치료한다.")
    localizer = Localizer(llm, model="gemini-3.5-flash")

    localizer.localize_payload(
        {"a": "It has the power to heal."}, block=_VALUE_LAYER_BLOCK, glossary_rows=_NAME_ROWS, cache=cache
    )
    assert llm.calls == []

    localizer.localize_payload(
        {"b": "Power heals Denji."}, block=_VALUE_LAYER_BLOCK, glossary_rows=_NAME_ROWS, cache=cache
    )
    assert len(llm.calls) == 1 and "Power => 파워" in llm.calls[0]


def test_repair_glossary_terms_name_row_source_lowercase_only_is_not_carried_by_the_note():
    """심판이 확정 표기 목록을 근거로 「파워」를 요구해도, 원문이 power를 보통 낱말로만 쓰면 수리 입력에
    그 행을 싣지 않는다 — 실리면 수리가 표기를 문장에 끼워 넣었다(체인소 맨 수리 10콜 중 10콜)."""
    from pipeline.materialize.localize import repair_glossary_terms

    terms, names = _name_terms()
    note = ["「힘을 갈망하는 인간」 → 「확정 표기 ‘파워’로 옮겨야 한다. Power」"]

    assert "Power" not in repair_glossary_terms("Humans who crave power gather.", note, terms, names)
    # 원문이 대문자로 부르면 지금처럼 싣는다.
    assert "Power" in repair_glossary_terms("Power craves blood.", note, terms, names)
    # 이름 집합을 안 넘기면 종전대로 실린다(③ 경로).
    assert "Power" in repair_glossary_terms("Humans who crave power gather.", note, terms)


def test_repair_glossary_terms_name_row_source_never_calls_it_keeps_the_alias_rescue():
    """제외는 「소문자로만 나올 때」뿐이다 — 원문이 그 이름을 아예 안 부르거나 다른 말로 부른 자리(「Uri was
    murdered.」의 「Uri Reiss」)에 지적이 표기를 적으면 지금처럼 실린다(별칭 구제)."""
    from pipeline.materialize.localize import name_form_surfaces, repair_glossary_terms

    rows = [
        glossary("3:character:uri-reiss", "Uri Reiss", display_ko="우리 라이스"),
        glossary("3:character:rod-reiss", "Rod Reiss", display_ko="로드 라이스"),
    ]
    terms = {"Uri Reiss": "우리 라이스", "Rod Reiss": "로드 라이스"}
    picked = repair_glossary_terms(
        "Uri was murdered.", ["「유리」 → 두 곳의 ‘유리’를 ‘우리’로 표기."], terms, name_form_surfaces(rows)
    )

    assert set(picked) == {"Uri Reiss"}


@pytest.mark.parametrize(
    ("text", "surface", "expected"),
    [
        ("Humans who crave power gather.", "Power", True),
        ("Power craves power.", "Power", False),
        ("Uri was murdered.", "Uri Reiss", False),
        ("Nobody is here.", "Power", False),
        ("He swings his katana wildly.", "Katana Man", True),
        ("He swings his katana man-like.", "Katana Man", False),
        ("Kobeni faces the Katana Man.", "Katana Man", False),
        ("POWER and power.", "Power", False),
        ("a key 3:character:power.ab12.img and power", "Power", False),
        ("Megumi fights. 8:character:megumi-fushiguro", "Fushiguro", False),
    ],
    ids=["lower-only", "mixed-case", "upper-short-name", "absent", "multiword-word-lower",
         "multiword-whole-lower", "multiword-upper", "all-caps", "machine-key", "hyphen-slug-word"],
)
def test_lowercase_only_mention_true_only_when_no_name_form_occurrence(text, surface, expected):
    """제외 조건은 「낱말이 원문에 있고, 이름 꼴(대문자 시작·전부 대문자·기계 키) 등장이 하나도 없다」이다.
    원어 전체가 첫 번역 기준으로 불린 행(소문자로 통째 나온 여러 낱말 이름)과 키 슬러그의 둘째 낱말부터(성)는
    빼지 않는다."""
    from pipeline.materialize.localize import lowercase_only_mention

    assert lowercase_only_mention(text, surface) is expected


def test_instruction_retranslation_drops_name_rows_the_source_uses_only_as_common_nouns():
    """검수자 지침 콜은 전체 맵을 싣는다 — 다만 원문이 보통 낱말로만 쓴 이름 행은 뺀다. 「반드시 등재
    표기대로」 지시와 함께 「Power => 파워」가 실리면 지침 재번역이 「파워」 오역을 다시 만든다."""
    llm = FixtureLlm(default="")
    localizer = Localizer(llm, model="gemini-3.5-flash")

    localizer.localize_payload(
        {"a": "Humans who crave power gather."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=_NAME_ROWS,
        instruction="자연스럽게 다듬어 주세요.",
    )
    lowered = llm.calls[-1]
    localizer.localize_payload(
        {"a": "Power craves blood."},
        block=_VALUE_LAYER_BLOCK,
        glossary_rows=_NAME_ROWS,
        instruction="자연스럽게 다듬어 주세요.",
    )
    named = llm.calls[-1]

    assert "Power => 파워" not in lowered
    # 원문이 부르지 않는 다른 행은 지침 콜이 종전처럼 전부 싣는다.
    assert "Devil Fruit => 악마의 열매" in lowered and "Beam => 빔" in lowered
    assert "Power => 파워" in named


def test_judge_glossary_terms_name_row_lowercase_source_is_not_listed_even_if_the_view_has_the_notation():
    """심판 목록도 같은 기준이다 — 번역본에 남은 오역 「파워」가 표기 일치 규칙으로 목록에 오르면 심판이
    오역을 확정 표기로 읽는다. 원문이 인물을 부르면 그대로 싣는다."""
    from pipeline.materialize.localize import judge_glossary_terms

    terms, names = _name_terms()
    view = "파워를 갈망하는 인간들이 모인다."

    assert "Power" not in judge_glossary_terms("Humans who crave power gather.", view, terms, names)
    assert "Power" in judge_glossary_terms("Power craves blood.", view, terms, names)
    assert "Power" in judge_glossary_terms("Humans who crave power gather.", view, terms)


def test_judge_glossary_call_site_passes_name_rows_so_lowercase_power_view_omits_power():
    """조립의 심판 목록 호출부(`node._judge_glossary`)가 이름 행 집합을 넘긴다 — 넘기지 않으면 위 기준이
    심판 입력에 닿지 않는다."""
    from types import SimpleNamespace

    from pipeline.materialize.node import _judge_glossary

    lane = SimpleNamespace(glossary=tuple(_NAME_ROWS), masked_surfaces=(), translates=True)
    lowered = SimpleNamespace(source={"a": "Humans who crave power gather."})
    named = SimpleNamespace(source={"a": "Power craves blood."})
    view = {"a": "파워를 갈망하는 인간들이 모인다."}

    assert "Power" not in _judge_glossary(lane, lowered, view)
    assert "Power" in _judge_glossary(lane, named, view)


# ── 키 슬러그 낱말·소문자 여러 낱말 이름 ─────────────────────────────────
# 반증 재생: 이름 꼴 판정이 하이픈 뒤 슬러그 낱말(「megumi-fushiguro」의 fushiguro)을 소문자 보통 낱말로
# 읽어, 키만 부르는 원문에서 성 행이 첫 번역·심판 목록·수리 반려 보호를 잃었다(주술회전 심판 콜 원문
# 382개 중 47개). 소문자로 통째 나온 여러 낱말 이름(「a grasshopper curse」)은 첫 번역이 싣는데 수리·지침
# 경로가 빼 「주입 ⊇ 요구」가 그 경로에서 깨졌다.
_SLUG_ROWS = [
    glossary("8:character:fushiguro", "Fushiguro", display_ko="후시구로"),
    glossary("8:character:megumi-fushiguro", "Megumi Fushiguro", display_ko="후시구로 메구미"),
    glossary("8:character:toji-fushiguro", "Toji Fushiguro", display_ko="후시구로 토우지"),
    glossary("4:character:aki-hayakawa", "Hayakawa", display_ko="하야카와"),
    glossary(
        "8:character:grasshopper-curse", "Grasshopper curse", display_ko="메뚜기 주령", is_person=False
    ),
    *_NAME_ROWS,
]


def _slug_terms():
    from pipeline.materialize.localize import glossary_injection_terms, name_form_surfaces

    return glossary_injection_terms(_SLUG_ROWS), name_form_surfaces(_SLUG_ROWS)


@pytest.mark.parametrize(
    ("text", "surface"),
    [
        ("portrait 8:character:megumi-fushiguro.ab12.img", "Fushiguro"),
        ("4:character:aki-hayakawa", "Hayakawa"),
        ("Megumi summons his shikigami. 8:character:megumi-fushiguro", "Fushiguro"),
    ],
    ids=["image-key-surname", "bare-key-surname", "prose-and-key"],
)
def test_glossary_terms_for_hyphen_slug_words_are_name_form_so_surname_rows_stay_injected(text, surface):
    """기계 키는 계속 실린다 — 슬러그 첫 낱말만이 아니라 하이픈 뒤 낱말(성)도 이름 꼴이다."""
    from pipeline.materialize.localize import glossary_terms_for

    terms, names = _slug_terms()

    assert surface in glossary_terms_for(text, terms, names)
    assert surface in glossary_terms_for(text, terms)


def test_judge_glossary_terms_hyphen_slug_only_source_keeps_the_surname_rows():
    """심판 원문(뷰 원문 + 엔티티 키 값)이 성을 키 슬러그로만 부르면 성 행이 목록에 그대로 남는다 — 종전
    판정은 「Megumi Fushiguro」만 남기고 「Fushiguro」·「Toji Fushiguro」를 뺐다."""
    from pipeline.materialize.localize import judge_glossary_terms

    terms, names = _slug_terms()
    source = "Megumi summons his shikigami to fight. 8:character:megumi-fushiguro"
    view = "후시구로 메구미가 식신을 부른다."
    picked = judge_glossary_terms(source, view, terms, names)
    legacy = judge_glossary_terms(source, view, terms)

    assert {"Fushiguro", "Megumi Fushiguro", "Toji Fushiguro"} <= set(picked)
    assert set(picked) == set(legacy)


@pytest.mark.parametrize(
    "text",
    [
        "Inside the subway station, Yuji defeats a grasshopper curse guarding a tally.",
        "He swings like the katana man did.",
        "Megumi fights. 8:character:megumi-fushiguro",
        "Denji, Power and Beam face the Katana Man.",
    ],
    ids=["grasshopper-curse", "katana-man-lower", "hyphen-slug", "all-cased"],
)
def test_repair_and_instruction_terms_cover_every_row_the_stale_check_demands(text):
    """「주입 ⊇ 요구」는 수리 입력·검수자 지침 콜에도 선다 — 캐시 재번역 판정이 표기를 요구하는 행을 그 경로가
    빼면 수리·지침으로 나온 번역이 다음 재조립 때 판정에 걸려 지침 없는 첫 번역으로 되돌아간다."""
    from pipeline.materialize.localize import (
        _stale_against_glossary,
        drop_lowercase_only_names,
        glossary_terms_for,
        repair_glossary_terms,
    )

    terms, names = _slug_terms()
    demanded = {
        surface
        for surface, ko in terms.items()
        if _stale_against_glossary(text, "", {surface: ko}, names=names)
    }
    notes = ["「메뚜기 저주」 → 확정 표기 ‘메뚜기 주령’, ‘사무라이 소드’, ‘후시구로’를 지켜야 한다."]

    assert demanded
    assert demanded <= set(glossary_terms_for(text, terms, names))
    assert demanded <= set(repair_glossary_terms(text, notes, terms, names))
    assert demanded <= set(drop_lowercase_only_names(text, terms, names))


def test_judge_glossary_terms_lowercase_whole_multiword_name_row_called_by_source_is_kept():
    """원문이 소문자로 통째 부른 여러 낱말 이름 행(첫 번역이 싣는 행)은 번역본에 표기가 있어도 심판 목록에서
    빠지지 않는다 — 빠지면 심판이 그 표기의 근거를 잃는다. 원문이 낱말만 보통 낱말로 쓴 이름 행은 뺀다."""
    from pipeline.materialize.localize import judge_glossary_terms

    terms, names = _slug_terms()
    source = "Inside the subway station, Yuji defeats a grasshopper curse guarding a tally."
    picked = judge_glossary_terms(source, "유지가 메뚜기 주령을 쓰러뜨린다.", terms, names)
    lowered = judge_glossary_terms(
        "He swings his katana wildly.", "그가 사무라이 소드를 휘두른다.", terms, names
    )

    assert "Grasshopper curse" in picked
    assert "Katana Man" not in lowered
