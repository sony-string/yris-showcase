"""원천에 없는 이름 — 번역 층(재번역 뷰 빌드당 1회·잔존 시에만 가림·캐시 규율)과 능력·전투 행 원천 대조
가림 해제(한 낱말 일반어 명칭의 명칭 꼴 요구·표면별 해제·판정 기억). 실 LLM 0."""

from __future__ import annotations

import dataclasses
import unicodedata
from types import SimpleNamespace

import gates.sourced_names as sn
from gates.name_exposure import (
    NOUN_RIGHT_PREFIXES,
    mask_text,
    mask_word_text,
    one_syllable_tail_ok,
    present_surfaces,
)
from gates.sourced_names import SourceCorpus
from pipeline.materialize import node as mat_node
from pipeline.materialize.gates import (
    MASK_TOKEN,
    CastNames,
    MaskedSurfaces,
    count_mask_tokens,
    masked_name_surfaces,
    mentions_group_variant,
    translation_name_leaks,
)
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CLUE_BOARD, NameSource
from pipeline.materialize.node import (
    LanePipeline,
    RetranslationMemo,
    _lane_cache,
    _retranslate_unsourced_names,
    invalidate_cast_gate_cache,
    name_source_for,
    run_lane,
)
from pipeline.materialize.project import ProjectionContext
from pipeline.process.models import NamePolicyRow

from tests.support.materialize import FixtureLlm


def _src(*episodes: str, eq=None):
    """회차 원천들 → 마지막 회차 경계의 원천 한 벌."""
    return SourceCorpus(list(enumerate(episodes, start=1)), eq or {}).upto(len(episodes))


EP1 = _src("The hand of a 60-meter Titan appears above the city's Wall.")
MASKED = MaskedSurfaces(
    prose=("Colossus Titan", "초대형 거인", "Grisha Yeager", "그리샤 예거"),
    structural=("포로",),
    groups=(("Colossus Titan", "초대형 거인"), ("Grisha Yeager", "그리샤 예거"), ("Captive", "포로")),
    source_names=(("Colossal Titan",), (), ()),
)
COLOSSUS = ("Colossus Titan", "초대형 거인")
SRC = "A colossal 60-meter Titan breaches Wall Maria."
LEAK = "60미터에 달하는 초대형 거인이 월 마리아를 돌파한다."
CLEAN = "60미터에 달하는 거대한 거인이 월 마리아를 돌파한다."


class _Cache:
    def __init__(self, entries=None):
        self.d = dict(entries or {})

    def get(self, s):
        return self.d.get(s)

    def put(self, s, t):
        self.d[s] = t


class _Localizer:
    """원문 하나를 번역하는 가짜 — 캐시에 없으면 다음 출력을 내고 캐시에 쓴다(실물과 같은 규율)."""

    def __init__(self, outputs, source=SRC):
        self.outputs = list(outputs)
        self.source = source
        self.calls = []

    def localize_payload(self, payload, **kw):
        self.calls.append(kw)
        cache = kw["cache"]
        text = cache.get(self.source)
        if text is None:
            text = self.outputs.pop(0)
            cache.put(self.source, text)
        return SimpleNamespace(ok=True, rendered=((self.source, text),), payload={"t": text})


def _lane(localizer, cache=None, masked=MASKED, source=EP1):
    return SimpleNamespace(
        name_source=source, masked_surfaces=masked, localizer=localizer, cache=cache,
        block="episode-summary", glossary=(), repair_notes=(), withdrawn_notations=frozenset(),
        instruction="", retired_notations=(), retranslation_memo=RetranslationMemo(),
    )


def _glossary(entity_id, en, ko, is_person=True):
    return SimpleNamespace(entity_id=entity_id, surface_en=en, display_ko=ko, is_person=is_person)


def _first(text=LEAK, source=SRC):
    return SimpleNamespace(ok=True, rendered=((source, text),), payload={"t": text})


# ── 번역 층 ──────────────────────────────────────────────────────────────────
def test_episode1_korean_proper_name_from_descriptive_source_is_caught() -> None:
    assert translation_name_leaks([(SRC, LEAK)], MASKED, SRC, EP1) == {SRC: ("초대형 거인",)}


def test_sourced_grounded_and_short_surfaces_are_not_retranslated() -> None:
    called = _src("Eren's father Grisha Jaeger leaves.", eq={"yeager": frozenset({"jaeger"})})
    pairs = [("His father leaves.", "그의 아버지 그리샤 예거가 떠난다.")]
    assert translation_name_leaks(pairs, MASKED, "His father leaves.", called) == {}
    core = "The Colossus Titan breaches Wall Maria."
    assert translation_name_leaks([(core, LEAK)], MASKED, core, EP1) == {}
    assert translation_name_leaks([("A captive.", "포로 한 명.")], MASKED, "A captive.", EP1) == {}


def test_no_korean_surface_in_translation_means_no_source_search(monkeypatch) -> None:
    def _boom(*_a, **_k):
        raise AssertionError("원천 검색이 돌면 안 된다")

    monkeypatch.setattr(sn, "sourced", _boom)
    assert translation_name_leaks([(SRC, CLEAN)], MASKED, SRC, _src("Nothing here.")) == {}


def test_source_called_other_spelling_is_not_a_leak() -> None:
    """정책 표면 「Colossus Titan」, 원천 「Colossal Titan」 — 이어진 글로서리 원어가 원천 대조에 든다."""
    src3 = "Keith Sadies asks Eren about the titan that broke the gate."
    ep3 = _src("Keith Sadies presses Eren for details of the Colossal Titan.")
    pairs = [(src3, "키스 샤디스가 초대형 거인에 대해 묻는다.")]
    assert translation_name_leaks(pairs, MASKED, src3, ep3) == {}
    # 이어진 원어가 없어도 철자 근사(colossus≈colossal, titan 정확)로 원천이 부른 이름이다.
    no_origin = MaskedSurfaces(prose=MASKED.prose, structural=MASKED.structural, groups=MASKED.groups)
    assert translation_name_leaks(pairs, no_origin, src3, ep3) == {}
    # 머리어만 같은 다른 이름은 근사가 아니다 — 원천이 「Attack Titan」만 불렀으면 「초대형 거인」은 누출이다.
    other = _src("Keith Sadies presses Eren for details of the Attack Titan.")
    assert translation_name_leaks(pairs, no_origin, src3, other) == {src3: ("초대형 거인",)}


def test_source_called_other_surname_spelling_is_not_a_leak() -> None:
    """정책 표면 「Levi Ackerman」, 원천 「Levi Ackermann」(41화) — 원천이 부른 뒤로는 번역 누출이 아니다."""
    masked = MaskedSurfaces(
        prose=("Levi Ackerman", "리바이 아커만"), groups=(("Levi Ackerman", "리바이 아커만"),)
    )
    core = "Levi and Kenny face each other."
    pairs = [(core, "리바이 아커만과 케니가 마주한다.")]
    episodes = ["Levi returns to the Walls."] * 40 + ["Levi Ackermann confronts Kenny."]
    corpus = SourceCorpus(list(enumerate(episodes, start=1)), {})
    assert translation_name_leaks(pairs, masked, core, corpus.upto(41)) == {}
    assert translation_name_leaks(pairs, masked, core, corpus.upto(40)) == {core: ("리바이 아커만",)}
    # 한 토큰 표면과 조각 경계는 근사로 잇지 않는다.
    assert not sn.near_sourced("Levi", "levy")
    assert not sn.near_sourced("Levi Ackerman", sn.fold_pieces(["Levi", "Ackermann family"]))


def test_korean_syllables_across_a_space_or_inside_a_word_are_not_a_leak() -> None:
    """띄어쓰기·어절 경계를 넘은 음절 이음(「~으로 그의」·「경우도」·「언젠가 비행선」)은 이름이 아니다."""
    masked = MaskedSurfaces(
        prose=("Rogue", "로그", "Udo", "우도", "Gabi", "가비"),
        groups=(("Rogue", "로그"), ("Udo", "우도"), ("Gabi", "가비")),
    )
    core = "Yelena follows Zeke's plan."
    pairs = [(core, "옐레나는 신념으로 그의 계획을 따른다. 그런 경우도 있다. 언젠가 비행선을 탄다.")]
    nothing = _src("Yelena follows Zeke.")
    assert translation_name_leaks(pairs, masked, core, nothing) == {}
    # 낱말로 선 이름은 조사가 붙어도 종전대로 잡는다.
    named = [(core, "우도가 달려온다.")]
    assert translation_name_leaks(named, masked, core, nothing) == {core: ("우도",)}
    # 앞 낱말 끝에 붙은 접두 음절(「기반」의 「반」)은 접두가 아니다 — 붙은 덩어리 전체가 접두여야 한다.
    marley = MaskedSurfaces(prose=("Marley", "마레"), groups=(("Marley", "마레"),))
    assert translation_name_leaks([(core, "기반마레 계획.")], marley, core, nothing) == {}
    # 두 음절 표면 사이에 공백이 낀 자리(「전 사단」)도 이름이 아니다.
    warrior = MaskedSurfaces(prose=("Warrior", "전사"), groups=(("Warrior", "전사"),))
    assert translation_name_leaks([(core, "모든 전 사단이 움직인다.")], warrior, core, nothing) == {}


def test_names_followed_by_copula_or_suffix_and_spaced_variants_are_still_caught() -> None:
    """치환 축이 못 보는 서술격·접미 부착(「~임을」·「~원」)과 띄어 쓴 변형(「트로스트 구」)도 이름이다."""
    masked = MaskedSurfaces(
        prose=(
            "Historia Reiss", "히스토리아 레이스", "Trost District", "트로스트구",
            "Scout Regiment", "조사병단",
        ),
        groups=(
            ("Historia Reiss", "히스토리아 레이스"),
            ("Trost District", "트로스트구"),
            ("Scout Regiment", "조사병단"),
        ),
    )
    core = "She reveals her true name."
    nothing = _src("She reveals her true name.")
    ko = "그녀는 자신이 히스토리아 레이스임을 밝힌다. 트로스트 구의 문이 막힌다. 조사병단원이 떠난다."
    leaks = translation_name_leaks([(core, ko)], masked, core, nothing)
    assert set(leaks[core]) == {"히스토리아 레이스", "트로스트구", "조사병단"}
    # 어절 첫머리의 한자어 접두(「반마레 의용병」 — Anti-Marleyan)가 붙어도 이름이다. NFD 원문도 같다.
    marley = MaskedSurfaces(prose=("Marley", "마레"), groups=(("Marley", "마레"),))
    prefixed = "옐레나는 반마레 의용병을 이끈다."
    for ko in (prefixed, unicodedata.normalize("NFD", prefixed)):
        assert translation_name_leaks([(core, ko)], marley, core, nothing) == {core: ("마레",)}, ko
    # 호환 자모를 문장부호로 쓴 자리(「그 사람ㅡ히스토리아ㅡ」·「엘런ㆍ히스토리아」)는 경계다.
    historia = MaskedSurfaces(prose=("Historia", "히스토리아"), groups=(("Historia", "히스토리아"),))
    for ko in ("그 사람ㅡ히스토리아ㅡ은 왕이었다.", "엘런ㆍ히스토리아가 왔다."):
        assert translation_name_leaks([(core, ko)], historia, core, nothing) == {core: ("히스토리아",)}, ko


def test_a_short_surface_at_the_head_of_a_longer_ordinary_word_is_not_a_leak() -> None:
    """짧은 표기가 더 긴 보통 낱말의 앞머리인 자리(「마이너스」·「기적같은」·「진짜」)와, 한 토큰 표기가 문장
    경계나 낱말 가운데를 넘어 이어진 자리(「엘디아. 인구」·「조사병단 원정대」·「ジークフリート」)는 이름이
    아니다 — 재번역해도 그대로 남는 맞는 번역이라, 잡으면 뷰를 만들 때마다 재번역 1콜을 쓰고 남은 자리를
    그대로 가려 본문을 깬다."""
    core = "Less than one remains."
    nothing = _src("Yuji fights a cursed spirit at the school.")
    for latin, ko, text in (
        ("Maiden", "마이", "마이너스 하나가 남는다."),
        ("Miracle Worker", "기적", "기적같은 일이었다."),
        ("Power", "파워", "파워풀한 공격이다."),
        # 한 음절 이름은 한자어 접두 예외도, 축약·접미 음절도 받지 않는다(주술회전 「진」).
        ("Jin", "진", "메이메이의 전진을 막는다. 진정한 힘을 진짜로 보인다. 진지한 얼굴로 진형을 갖춘다."),
        ("Eldian", "엘디아인", "그곳은 엘디아. 인구가 줄었다."),
        # 문장 경계(마침표+공백)를 넘은 이음은 뒤가 조사여도 이름이 아니다.
        ("Trost District", "트로스트구", "목적지는 트로스트. 구의 문이 막혔다."),
        ("Scout", "조사병단원", "조사병단 원정대가 출발했다."),
        ("Zeke", "ジーク", "ジークフリートが来た。"),
    ):
        masked = MaskedSurfaces(prose=(latin, ko), groups=((latin, ko),))
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {}, text
    # 짧은 이름 뒤의 조사·서술격 축약·부르는 말·접미, 세 음절 이상 이름의 띄어 쓴 변형은 그대로 이름이다.
    # NFD 원문도 같다.
    def _group(latin, ko):
        return MaskedSurfaces(prose=(latin, ko), groups=((latin, ko),))

    zeke, udo = _group("Zeke", "지크"), _group("Udo", "우도")
    marley, jin = _group("Marley", "마레"), _group("Jin", "진")
    for masked, text in (
        (udo, "그것은 우도다."), (udo, "범인은 우도였다."), (udo, "우도에게 묻는다."),
        (zeke, "짐승 거인의 정체는 지크며, 그는 이복형이다."), (zeke, "적의 수장은 지크고 그 뒤에 섰다."),
        (zeke, "범인이 지크면 설명된다."), (zeke, "바로 지크지만 몰랐다."), (zeke, "지크니까 가능했다."),
        (zeke, "지크란 남자"), (zeke, "지크여, 대답하라."), (zeke, "지크파 병사들이 움직였다."),
        (zeke, "지크쪽 병력이 우세했다."), (_group("Eren", "에렌"), "에렌아, 일어나!"),
        (marley, "마레인 병사들이 후퇴한다."), (marley, "그곳이 마레임을 알게 된다."),
        (marley, "옐레나는 반마레 의용병을 이끈다."), (jin, "진은 아들에게 말한다."),
        # 고유명에 바로 붙는 한자어 명사(나라·학교·팀·편·말)도 그 이름의 등장이다.
        (marley, "바다 건너 마레국이 침공한다."), (marley, "그들은 마레어로 말한다."),
        (_group("Kyoto", "교토"), "교토교 학장은 침묵했다."),
        (_group("Reze", "레제"), "레제편은 여기서 끝난다."),
        (_group("The Rumbling", "땅울림"), "땅 울림이 시작되었다."),
        (_group("Yeagerists", "예거파"), "예거 파 병사들이 모였다."),
        (_group("Trost District", "트로스트구"), "트로스트 구의 문이 막힌다."),
    ):
        for variant in (text, unicodedata.normalize("NFD", text)):
            assert translation_name_leaks([(core, variant)], masked, core, nothing), variant


def test_a_person_name_is_not_found_across_a_space_it_does_not_have() -> None:
    """번역은 사람 이름 안을 띄우지 않는다 — 「하나 미만」은 숨은 인물 「하나미」가 아니다. 이걸 이름으로 보면
    재번역해도 맞는 번역이라 남고, 남은 이름을 가려 「[???]만이 남는다」로 본문이 깨진다. 띄어 쓴 변형은
    합성 용어(「땅 울림」·「트로스트 구」)에만 있어서 용어 표기는 종전대로 잡는다."""
    hanami = NamePolicyRow(anime_id=8, name_key="8:character:hanami", surface="Hanami", reveal_start=10,
                           source=NameSource.REGISTRY, surfaces=("Hanami",))
    glossary = [
        _glossary("8:character:hanami", "Hanami", "하나미"),
        _glossary("3:ability:the-rumbling", "The Rumbling", "땅울림", is_person=False),
        _glossary("3:place:trost-district", "Trost District", "트로스트구", is_person=False),
    ]
    trost = NamePolicyRow(anime_id=3, name_key="3:place:trost-district", surface="Trost District",
                          reveal_start=10, source=NameSource.REGISTRY, surfaces=("Trost District",))
    rows = [hanami, RUMBLING, trost, _korean_only("나나미", 8)]
    masked = masked_name_surfaces(rows, 5, glossary_rows=glossary)
    assert {"하나미", "나나미"} <= set(masked.person_names)
    assert not {"땅울림", "트로스트구"} & set(masked.person_names)
    core = "Less than one remains."
    nothing = _src("Yuji trains.")
    for text in ("하나 미만이 남는다.", "나나 미터 앞에 선다."):
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {}, text
    for text, surface in (
        ("하나미가 나타난다.", "하나미"),
        ("땅 울림이 시작되었다.", "땅울림"),
        ("트로스트 구의 문이 막힌다.", "트로스트구"),
    ):
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {core: (surface,)}, text
    # 남은 이름을 가릴 때도 띄어 쓴 자리는 건드리지 않는다.
    out = mask_word_text("하나 미만이 남는다. 하나미가 웃는다.", ["하나미"], unspaced={"하나미"})
    assert out == (f"하나 미만이 남는다. {MASK_TOKEN}가 웃는다.", ["하나미"])
    # 레인 끝까지: 재번역도 가림도 신호도 없다.
    lane, _ = _clue_lane(masked, {core: "하나 미만이 남는다."}, nothing)
    result = run_lane(_clue(core), lane)
    assert result.view["clue"][0]["title"] == "하나 미만이 남는다."
    assert (result.masking_fallback, result.masked_surfaces, lane.retranslation_memo.calls) == (False, (), 0)


def test_a_one_syllable_name_needs_a_whole_particle_tail() -> None:
    """한 음절 이름은 뒤 음절 하나로는 다른 낱말·다른 이름의 머리와 갈리지 않는다 — 「진이치를」(젠인
    진이치), 「진의를」(진의), 「진가를」은 조사처럼 보이는 음절이 붙었을 뿐 「진」이 아니다(운영 주술회전
    번역에 「진이치」 9곳). 어절 꼬리 전체가 호칭·조사·서술격으로 읽힐 때만 이름이다 — 찾기(낱말 축)와
    가리기(치환 축) 둘 다."""
    jin = MaskedSurfaces(prose=("Jin", "진"), groups=(("Jin", "진"),))
    core = "The elite unit is sent out."
    nothing = _src("Yuji trains.")
    for text in (
        "나오야, 란타, 진이치를 비롯한 정예 부대가 출동한다.",
        "켄자쿠의 진의를 의심한다.",
        "술식의 진가를 발휘한다.",
        "해가 진다.",
        "차를 진하게 우려낸다.",
        "수업 진도를 나간다.",
    ):
        assert translation_name_leaks([(core, text)], jin, core, nothing) == {}, text
        assert mask_text(text, ["진"]) == (text, []), text
    for text in (
        "와스케는 진에게 경고한다.",
        "진의 아내 카오리",
        "그 남자가 진이었다.",
        "진님은 웃었다.",
        "진에게서도 소식이 없다.",
        "아들 진과 함께",
        "진이라는 이름",
    ):
        assert translation_name_leaks([(core, text)], jin, core, nothing) == {core: ("진",)}, text
        assert MASK_TOKEN in mask_text(text, ["진"])[0], text


def test_one_syllable_tail_grammar_accepts_particle_and_copula_tails_only() -> None:
    """한 음절 이름 뒤 어절 꼬리 문법 — 조사·겹조사·호칭·서술격 활용은 받고, 조사처럼 보이는 음절로
    시작하는 다른 낱말(「이치를」·「의를」·「가를」·「도를」·「로를」·「하게」)은 받지 않는다. 받침 있는
    이름 뒤 서술격은 「이」가 줄지 않는다(「진다」는 아니고 「진이다」), 받침 없는 이름은 준 꼴도 받는다."""
    legit = (
        "", "은", "는", "이", "가", "을", "를", "의", "도", "만", "에", "에게", "에게는", "에게서",
        "에게도", "에서", "과", "과의", "와", "이랑", "하고", "까지", "까지도", "부터", "처럼", "보다",
        "보다도", "만큼", "으로", "으로서", "으로부터", "조차", "마저", "밖에", "이나", "이든", "이라도",
        "이야", "이여", "아", "이다", "이었다", "이었고", "이었던", "이었지만", "이라는", "이라고", "이며",
        "이고", "이면", "이지만", "이니까", "이므로", "이기에", "이자", "이란", "인", "임을", "일지", "씨",
        "씨가", "님", "님은", "님의", "군", "양", "짱", "들", "들이", "측", "측은", "네", "답게", "다운",
        "스러운", "식", "풍", "류", "만을", "만이", "만의", "에는", "에도",
    )
    for tail in legit:
        assert one_syllable_tail_ok("진", tail), tail
    for tail in (
        "의를", "가를", "도를", "로를", "이치를", "이치와", "이치", "하게", "하다", "다", "일보", "에어",
        "짜",
    ):
        assert not one_syllable_tail_ok("진", tail), tail
    assert one_syllable_tail_ok("모", "다") and one_syllable_tail_ok("모", "였다")


def test_word_axis_sits_between_the_replace_and_detect_axes() -> None:
    """낱말 축 ⊆ 검출 축이고 치환 축 ⊆ 낱말 축 — 가릴 수 있는 등장은 번역 누출 검사도 본다."""
    surfaces = [
        "로그", "우도", "가비", "전사", "히스토리아 레이스", "트로스트구", "마레", "Levi",
        "마이", "기적", "하나미", "진",
    ]
    texts = [
        "신념으로 그의 계획을 따른다. 그런 경우도 있다.", "언젠가 비행선을 탄다.", "우도가 달려온다.",
        "모든 전 사단이 움직인다. 전사가 돌아온다.", "자신이 히스토리아 레이스임을 밝힌다.",
        "트로스트 구의 문, 트로스트구에서.", "반마레 의용병과 마레의 전사들.", "리바이와 Levi가 온다.",
        "마이너스 하나, 마이가 웃는다.", "기적같은 일, 기적적으로, 기적이다.", "하나 미만, 하나미가 온다.",
        "우도다. 우도였다. 마레인 병사.",
        "진이치를 비롯한 정예, 진에게 경고, 진의를 의심, 진이었다.",
    ]
    for text in texts:
        strict = set(present_surfaces(text, surfaces, strict=True))
        word = set(present_surfaces(text, surfaces, strict=False, word=True))
        loose = set(present_surfaces(text, surfaces, strict=False))
        assert strict <= word <= loose, text


def _korean_only(key, anime_id=3):
    return NamePolicyRow(anime_id=anime_id, name_key=key, surface=key, reveal_start=None,
                         source=NameSource.ROSTER, surfaces=(key,))


def _cast(*names, ref=""):
    """출연 목록 — 이름 하나가 인물 하나(레지스트리 키 없음)."""
    return tuple(CastNames(ref, (name,)) for name in names)


def _source_names_of(masked, surface):
    return set(masked.source_names[next(i for i, g in enumerate(masked.groups) if surface in g)])


def test_korean_only_row_is_judged_through_glossary_body_plus_suffix() -> None:
    """병기 없는 명단 행 「마레인」 — 인물 아닌 글로서리 「Marleyan → 마레」 + 「인」으로 원천을 대조한다."""
    glossary = [
        _glossary("3:term:marleyan", "Marleyan", "마레", is_person=False),
        _glossary("3:term:marley", "Marley", "마레", is_person=False),
    ]
    masked = masked_name_surfaces([_korean_only("마레인")], 60, glossary_rows=glossary)
    assert _source_names_of(masked, "마레인") == {"Marleyan", "Marley"}
    assert "마레인" in masked.prose  # 가림 목록은 그대로다.
    core = "The Marleyan soldiers retreat."
    pairs = [(core, "마레인 병사들이 후퇴한다.")]
    episodes = ["Eren trains with the Scouts."] * 56 + ["Marleyan troops fight overseas."] * 4
    corpus = SourceCorpus(list(enumerate(episodes, start=1)), {})
    assert translation_name_leaks(pairs, masked, core, corpus.upto(60)) == {}
    # 원천이 몸통의 원어를 아직 부르지 않았으면 이어진 묶음도 누출이다.
    assert translation_name_leaks(pairs, masked, core, corpus.upto(56)) == {core: ("마레인",)}


def test_korean_only_row_without_a_bridge_stays_conservative() -> None:
    """이을 수 없는 한글 전용 행은 보수 판정 그대로다 — 몸통 없음(「지배의 악마」)·한 글자 몸통(「케인」)·
    인물 몸통(「케롤라인」)·호칭(「아커만 씨」)·일반어 원어(「파워인」)·원어가 이미 있는 묶음(「레제인」)."""
    glossary = [
        _glossary("4:term:devil", "Devil", "악마", is_person=False),
        _glossary("4:character:makima", "Makima", "마키마"),
        _glossary("4:term:ke", "Ke", "케", is_person=False),
        _glossary("4:term:reze", "Reze", "레제", is_person=False),
        _glossary("4:character:carola", "Carola", "케롤라"),
        _glossary("4:term:ackerman", "Ackerman", "아커만", is_person=False),
        _glossary("4:term:power", "Power", "파워", is_person=False),
    ]
    reze = NamePolicyRow(anime_id=4, name_key="레제인", surface="레제인", reveal_start=None,
                         source=NameSource.ROSTER, surfaces=("레제인",), readings=("Rezein",))
    # 한 표면만 이어지는 묶음도 잇지 않는다 — 원천 대조가 묶음 단위라 다른 표면(「비밀 전사」)까지 풀린다.
    mixed = NamePolicyRow(anime_id=4, name_key="레제인", surface="레제인", reveal_start=None,
                          source=NameSource.ROSTER, surfaces=("레제인", "비밀 전사"))
    plain = ("지배의 악마", "케인", "케롤라인", "아커만 씨", "파워인")
    rows = [*(_korean_only(k, 4) for k in plain), reze]
    masked = masked_name_surfaces(rows, 12, glossary_rows=glossary)
    for key in plain:
        assert _source_names_of(masked, key) == set(), key
    assert _source_names_of(masked_name_surfaces([mixed], 12, glossary_rows=glossary), "비밀 전사") == set()
    assert _source_names_of(masked, "레제인") == {"Rezein"}
    core = "Makima smiles at Denji."
    pairs = [(core, "지배의 악마 마키마가 덴지에게 웃는다.")]
    called = _src("Makima, a Public Safety Devil Hunter, smiles at Denji.")
    assert translation_name_leaks(pairs, masked, core, called) == {core: ("지배의 악마",)}


def test_a_korean_only_roster_name_the_original_string_names_is_not_a_leak() -> None:
    """원어 없는 명단 행(「레이븐」·「버커니어」)은 원천에 물어볼 이름이 없어 번역에 나오기만 하면
    누출이었다 — 영어 뷰는 「Lieutenant General Raven」인데 한국어 뷰만 「[???] 중장」(운영 강철의 연금술사).
    출연 목록의 라틴 이름 가운데 그 표기가 토큰 대 토큰으로 옮긴 것(닻)을 그 문자열의 원문이 이름 꼴로 부르면
    누출이 아니다. 같은 뷰의 다른 문자열이 이름 없이 서술만 했는데 번역이 이름을 썼으면 그 문자열은 종전대로
    누출이다. 소문자 보통 낱말(「a raven」)은 이름이 아니고, 닻이 없으면(출연 목록 미공급) 종전대로다."""
    rows = [_korean_only("레이븐", 13), _korean_only("버커니어", 13)]
    cast = ("Raven", "Buccaneer", "Olivier Mira Armstrong")
    masked = masked_name_surfaces(rows, 36, cast_members=_cast(*cast))
    named = "Olivier Armstrong vs. Lieutenant General Raven"
    captain = "Captain Buccaneer holds the gate."
    described = "The Lieutenant General falls into the trap."
    bird = "A raven circles the fort."
    pairs = [
        (named, "올리비에 암스트롱 vs 레이븐 중장"),
        (captain, "버커니어 대위가 문을 지킨다."),
        (described, "레이븐 중장이 함정에 빠진다."),
        (bird, "레이븐이 요새를 맴돈다."),
    ]
    core = " ".join(text for text, _ in pairs)
    source = _src("Ed arrives in the north.")
    assert translation_name_leaks(pairs, masked, core, source) == {
        described: ("레이븐",), bird: ("레이븐",)
    }
    unanchored = masked_name_surfaces(rows, 36)
    assert set(translation_name_leaks(pairs, unanchored, core, source)) == {named, captain, described, bird}


def test_korean_anchors_take_whole_tokens_of_known_names_and_leave_the_mask_list_alone() -> None:
    """닻은 출연 목록·인물 글로서리 이름 전체(직함 낱말만 뗀 것)와 토큰 대 토큰으로 맞을 때만 생긴다 —
    부분명(「Rod Reiss」의 「Reiss」)·원어 있는 묶음·짧은 구조 필드 표면에는 없다. 가림 목록은 그대로다."""
    rows = [
        _korean_only("히스토리아 레이스"),
        _korean_only("사카모토 아오이"),
        _korean_only("레이븐"),
        _korean_only("스카"),
        NamePolicyRow(anime_id=3, name_key="히스토리아", surface="히스토리아", reveal_start=None,
                      source=NameSource.ROSTER, surfaces=("히스토리아", "Historia")),
    ]
    cast = ("Rod Reiss", "Aoi Sakamoto", "Lieutenant General Raven", "Scar")
    anchored = masked_name_surfaces(rows, 20, cast_members=_cast(*cast))
    plain = masked_name_surfaces(rows, 20)
    assert dict((s, (names, owners)) for s, names, owners in anchored.korean_anchors) == {
        "사카모토 아오이": (("Aoi Sakamoto",), ()),
        "레이븐": (("Raven",), ()),
    }
    assert (anchored.prose, anchored.structural) == (plain.prose, plain.structural)
    assert anchored.groups == plain.groups
    assert anchored.grounded_in("Aoi Sakamoto smiles.").korean_anchors == anchored.korean_anchors


def test_a_korean_only_notation_gets_no_anchor_on_one_word_of_a_longer_name() -> None:
    """이름 일부에는 닻을 두지 않는다 — 소리만 맞은 다른 사람의 성이나 이름 하나(「카르가라」↔「Eren
    Krueger」의 「Krueger」, 「카시마」↔「Kasumi Miwa」의 「Kasumi」, 「카르네」↔「Karina Braun」의
    「Karina」)에 닻이 내리면 그 인물을 부른 문자열에서 번역이 세계 지식으로 넣은 표기가 풀린다. 직함 낱말만
    뗀 이름 전체(「Lieutenant General Raven」의 「Raven」)와 맞는 표기는 닻이 남는다."""
    cast = _cast("Eren Krueger", "Kasumi Miwa", "Karina Braun", "Lieutenant General Raven")
    rows = [_korean_only(k) for k in ("카르가라", "카시마", "카르네", "미와 카스미", "레이븐")]
    masked = masked_name_surfaces(rows, 60, cast_members=cast)
    assert dict((s, names) for s, names, _ in masked.korean_anchors) == {
        "미와 카스미": ("Kasumi Miwa",),
        "레이븐": ("Raven",),
    }
    owl = "Eren Krueger reveals himself as the Owl."
    assert translation_name_leaks(
        [(owl, "에렌 크루거가 카르가라 앞에서 부엉이임을 밝힌다.")], masked, owl, _src("Eren trains.")
    ) == {owl: ("카르가라",)}


def test_a_whole_name_match_that_also_fits_part_of_another_name_has_no_anchor() -> None:
    """이름 전체 대응만 닻이 되지만, 그 표기가 다른 사람 이름의 일부에도 맞으면 두 이름에 맞은 표기로 세어
    닻을 버린다 — 「브루노」는 「Furuno」 전체와 「Bruno Buccellati」의 「Bruno」에 함께 맞는다. 일부 대응을
    아예 안 보면 이 모호함이 사라져 소리 우연인 「Furuno」 닻이 살아난다. 일부에만 맞는 표기는 닻이 없다."""
    only_whole = masked_name_surfaces([_korean_only("브루노")], 60, cast_members=_cast("Furuno"))
    assert [(s, names) for s, names, _ in only_whole.korean_anchors] == [("브루노", ("Furuno",))]
    both = masked_name_surfaces(
        [_korean_only("브루노")], 60, cast_members=_cast("Furuno", "Bruno Buccellati")
    )
    assert both.korean_anchors == ()
    only_part = masked_name_surfaces([_korean_only("브루노")], 60, cast_members=_cast("Bruno Buccellati"))
    assert only_part.korean_anchors == ()


def test_a_korean_only_full_name_needs_every_token_in_the_original() -> None:
    """부분명은 이름 전체를 부른 것이 아니다 — 원문이 성(「Reiss」)만 불렀는데 번역이 「히스토리아
    레이스」를 쓰면 누출이고, 원문이 이름 전체를 부르면 아니다. 성-이름 순 명단 표기는 이름-성 순 원문과도
    맞는다."""
    masked = masked_name_surfaces(
        [_korean_only("히스토리아 레이스"), _korean_only("사카모토 아오이", 103)],
        20,
        cast_members=_cast("Rod Reiss", "Historia Reiss", "Aoi Sakamoto"),
    )
    source = _src("Eren trains with the Scouts.")
    partial = "Rod Reiss's daughter hides among the trainees."
    full = "Krista reveals she is Historia Reiss."
    flipped = "Aoi Sakamoto runs the store."
    pairs = [
        (partial, "로드 레이스의 딸 히스토리아 레이스가 훈련병 사이에 숨는다."),
        (full, "크리스타는 자신이 히스토리아 레이스임을 밝힌다."),
        (flipped, "사카모토 아오이가 가게를 운영한다."),
    ]
    assert translation_name_leaks(pairs, masked, partial + full + flipped, source) == {
        partial: ("히스토리아 레이스",)
    }


def test_a_korean_only_descriptor_is_judged_by_its_possessive_owner() -> None:
    """「소유자의 꼬리」 꼴 명단 행(「그리드의 부하」)은 소유자(인물 글로서리 「Greed → 그리드」)를 원문이
    소유격·「of」로 부른 문자열에서 누출이 아니다(운영: 관계도 18장의 「[???]로 행동」). 소유자를 그렇게
    부르지 않은 문자열에서 번역이 그 표기를 썼으면 종전대로 누출이다. 소유자 닻은 꼬리가 소속·동행 낱말일
    때만 생긴다 — 용어형(「유미르의 백성」)·혈연(「그리드의 아들」) 꼬리는 원문이 소유자를 소유격으로
    불러도 번역이 세계 지식으로 붙여 쓴 명칭일 수 있어 풀지 않는다."""
    glossary = [
        _glossary("13:character:greed", "Greed", "그리드"),
        _glossary("3:character:ymir", "Ymir", "유미르"),
    ]
    masked = masked_name_surfaces([_korean_only("그리드의 부하", 13)], 45, glossary_rows=glossary)
    assert masked.korean_anchors == (("그리드의 부하", (), ("Greed",)),)
    terms = masked_name_surfaces(
        [_korean_only("유미르의 백성"), _korean_only("그리드의 아들", 13)], 45, glossary_rows=glossary
    )
    assert terms.korean_anchors == ()
    power = "Ymir's power awakens in Eren."
    assert translation_name_leaks(
        [(power, "유미르의 백성의 힘이 에렌 안에서 깨어난다.")], terms, power, _src("Eren trains.")
    ) == {power: ("유미르의 백성",)}
    source = _src("Ed arrives in Dublith.")
    possessive = "Acts with Darius and Heinkel as Greed's subordinate."
    of_form = "Acts as a subordinate of Greed."
    unowned = "Greed laughs at the alchemist."
    pairs = [
        (possessive, "다리우스, 하인켈과 함께 그리드의 부하로 행동"),
        (of_form, "그리드의 부하로 행동한다."),
        (unowned, "그리드의 부하가 연금술사를 비웃는다."),
    ]
    assert translation_name_leaks(pairs, masked, possessive + of_form + unowned, source) == {
        unowned: ("그리드의 부하",)
    }


def test_an_owner_anchor_needs_a_relation_word_next_to_the_possessive() -> None:
    """소유자 닻은 원문의 소유격·「of」 몇 낱말 안에 영어 소속·동행 낱말이 있을 때만 푼다 — 소유자를 불렀을
    뿐 그 무리를 부르지 않은 문자열(「Greed's plan fails」)에 번역이 세계 지식으로 「그리드의 부하」를 써
    넣으면 누출이다. 사람 사이 관계로만 쓰이는 낱말은 낱말 두 개까지 끼어도 되고(「Greed's loyal chimera
    men」), 동사나 일반 명사로 흔한 무리 낱말(guard·army·party 등)은 소유격 바로 뒤나 「of」 바로 앞에 붙을
    때만 받는다(「Greed's chimeras guard the bar.」·「Greed's plan kills guards」는 누출)."""
    glossary = [_glossary("13:character:greed", "Greed", "그리드")]
    masked = masked_name_surfaces([_korean_only("그리드의 부하", 13)], 45, glossary_rows=glossary)
    unattached = "Greed's plan fails as the soldier flees."
    far = "Greed's plan works and later his men flee."
    gap = "Greed's loyal chimera men guard the bar."
    one_of = "Martel is one of Greed's men."
    of_gap = "Dorochet serves as a loyal bodyguard of Greed."
    loyal_of = "Martel is a loyal subordinate of Greed."
    kills = "Greed's plan kills guards at the gate."
    verb = "Greed's chimeras guard the bar."
    scatters = "Greed's attack scatters the army."
    guards = "Greed's guards hold the gate."
    army_of = "The army of Greed waits in Dublith."
    pairs = [
        (unattached, "그리드의 계획이 실패하고 그리드의 부하가 도망친다."),
        (far, "그리드의 계획이 통하고 그리드의 부하가 도망친다."),
        (gap, "그리드의 부하인 키메라들이 바를 지킨다."),
        (one_of, "마텔은 그리드의 부하다."),
        (of_gap, "도르체트는 그리드의 부하로 호위를 맡는다."),
        (loyal_of, "마텔은 그리드의 충직한 부하다."),
        (kills, "그리드의 계획이 문의 경비를 죽이고 그리드의 부하가 달아난다."),
        (verb, "그리드의 부하 키메라들이 바를 지킨다."),
        (scatters, "그리드의 공격이 군을 흩뜨리고 그리드의 부하가 웃는다."),
        (guards, "그리드의 부하들이 문을 지킨다."),
        (army_of, "그리드의 부하들이 더블리스에서 기다린다."),
    ]
    core = " ".join(text for text, _ in pairs)
    assert translation_name_leaks(pairs, masked, core, _src("Ed arrives in Dublith.")) == {
        unattached: ("그리드의 부하",),
        far: ("그리드의 부하",),
        kills: ("그리드의 부하",),
        verb: ("그리드의 부하",),
        scatters: ("그리드의 부하",),
    }


def test_an_anchor_on_a_name_with_another_korean_notation_is_dropped() -> None:
    """소리 대응만으로는 상관없는 인물에도 닻이 내린다(「카라스」↔「Klaus」). 그 라틴 이름이 이미 다른 한국어
    표기를 가지면(인물 글로서리·사람 이름 정책 행·레지스트리 키로 이어진 출연 목록 1인) 그 표기 낱말에 이
    표기가 없는 한 닻을 버린다 — 그 인물을 부르기만 한 문자열에 번역이 세계 지식으로 넣은 표기는 종전대로
    누출이다. 그 이름의 한국어 표기가 없거나 이 표기를 품으면(「Lieutenant General Raven → 레이븐 중장」) 닻은
    남는다."""
    klaus = [_glossary("3:character:klaus", "Klaus", "클라우스")]
    cast = _cast("Klaus")
    masked = masked_name_surfaces([_korean_only("카라스")], 60, glossary_rows=klaus, cast_members=cast)
    assert masked.korean_anchors == ()
    joins = "Klaus joins the Restorationists."
    assert translation_name_leaks(
        [(joins, "클라우스가 카라스와 함께 복권파에 합류한다.")], masked, joins, _src("Eren trains.")
    ) == {joins: ("카라스",)}
    roster = NamePolicyRow(anime_id=3, name_key="클라우스", surface="클라우스", reveal_start=3,
                           source=NameSource.SUBTITLE, surfaces=("Klaus", "클라우스"))
    by_policy = masked_name_surfaces([_korean_only("카라스"), roster], 60, cast_members=cast)
    assert by_policy.korean_anchors == ()
    # 출연 목록에는 한국어가 없다 — 레지스트리 키로 이어진 글로서리 표기(「Zeke → 지크」)가 그 인물 이름
    # 「Zeke Yeager」의 표기다. 키가 없으면 「Yeager」의 표기를 모르므로 닻은 남는다.
    zeke = [_glossary("3:character:zeke", "Zeke", "지크")]
    akilia = [_korean_only("지크 아킬리아")]
    linked = masked_name_surfaces(
        akilia, 60, glossary_rows=zeke, cast_members=_cast("Zeke Yeager", ref="3:character:zeke")
    )
    unlinked = masked_name_surfaces(akilia, 60, glossary_rows=zeke, cast_members=_cast("Zeke Yeager"))
    assert linked.korean_anchors == ()
    assert unlinked.korean_anchors == (("지크 아킬리아", ("Zeke Yeager",), ()),)
    raven = [_glossary("13:character:raven", "Lieutenant General Raven", "레이븐 중장")]
    raven_row = [_korean_only("레이븐", 13)]
    kept = masked_name_surfaces(raven_row, 36, glossary_rows=raven, cast_members=_cast("Raven"))
    alone = masked_name_surfaces(raven_row, 36, cast_members=_cast("Raven"))
    assert kept.korean_anchors == alone.korean_anchors == (("레이븐", ("Raven",), ()),)


def test_a_multiword_notation_must_carry_the_known_notation_of_every_word() -> None:
    """여러 낱말 표기는 낱말마다 대응한 한국어 낱말이 그 라틴 낱말의 알려진 표기에 있어야 닻이 남는다 —
    성만 같은 「카비 브라운」은 「Gabi Braun → 가비 브라운」의 표기가 아니다(「카비」가 「Gabi」의 표기에
    없다). 낱말이 모두 맞으면 뒤집은 순서(「브라운 가비」·「사카모토 아오이」)도 남는다."""
    gabi = [_glossary("3:character:gabi", "Gabi Braun", "가비 브라운")]
    cast = _cast("Gabi Braun")
    rows = [_korean_only("카비 브라운")]
    surname_only = masked_name_surfaces(rows, 60, glossary_rows=gabi, cast_members=cast)
    assert surname_only.korean_anchors == ()
    called = "Gabi Braun aims at the airship."
    pairs = [(called, "가비 브라운이 카비 브라운과 함께 비행선을 겨눈다.")]
    assert translation_name_leaks(pairs, surname_only, called, _src("Eren trains.")) == {
        called: ("카비 브라운",)
    }
    every = masked_name_surfaces([_korean_only("브라운 가비")], 60, glossary_rows=gabi, cast_members=cast)
    assert every.korean_anchors == (("브라운 가비", ("Gabi Braun",), ()),)
    aoi = [_glossary("103:character:aoi", "Aoi Sakamoto", "아오이 사카모토")]
    flipped = masked_name_surfaces(
        [_korean_only("사카모토 아오이", 103)], 1, glossary_rows=aoi, cast_members=_cast("Aoi Sakamoto")
    )
    assert flipped.korean_anchors == (("사카모토 아오이", ("Aoi Sakamoto",), ()),)


def test_a_one_word_alias_that_is_a_common_english_word_is_not_anchor_material() -> None:
    """출연 목록의 한 낱말 별칭(본명 아님)이 영어 일반어(「Eyebrow」·「Curse」)면 닻 재료에서 뺀다 — 문장
    첫머리 대문자 보통 낱말이 이름 꼴로 맞는다. 일반어가 아닌 별칭(「Nishimiya」)과 일반어인 본명
    (「Raven」)은 닻 재료다."""
    erwin = (CastNames("3:character:erwin-smith", ("Erwin Smith", "Eyebrow"), ("Eyebrow",)),)
    eyebrow = masked_name_surfaces([_korean_only("와포루")], 60, cast_members=erwin)
    as_name = masked_name_surfaces([_korean_only("와포루")], 60, cast_members=_cast("Eyebrow"))
    assert eyebrow.korean_anchors == ()
    assert as_name.korean_anchors == (("와포루", ("Eyebrow",), ()),)
    raised = "Eyebrow raised, Erwin orders the charge."
    assert translation_name_leaks(
        [(raised, "와포루가 눈썹을 치켜든 채 엘빈이 돌격을 명한다.")], eyebrow, raised, _src("Eren trains.")
    ) == {raised: ("와포루",)}
    momo = (CastNames("113415:character:momo", ("Momo Nishimiya", "Nishimiya"), ("Nishimiya",)),)
    alias = masked_name_surfaces([_korean_only("니시미야", 113415)], 1, cast_members=momo)
    assert alias.korean_anchors == (("니시미야", ("Nishimiya",), ()),)
    raven = (CastNames("13:character:raven", ("Raven", "General Raven"), ("General Raven",)),)
    real = masked_name_surfaces([_korean_only("레이븐", 13)], 36, cast_members=raven)
    assert real.korean_anchors == (("레이븐", ("Raven",), ()),)


def test_a_notation_that_sound_matching_cannot_pin_to_one_name_has_no_anchor() -> None:
    """한 한국어 표기가 서로 다른 라틴 이름 둘 이상에 맞으면(「브루노」↔「Bruno」·「Braun」) 닻이 없다 — 철자
    흔들림(「Yuuji」·「Yuji」)과 낱말 순서는 같은 이름이다. 한 라틴 이름에 한국어 전용 표기 둘 이상이 닻으로
    남아도(「카르네」·「카이렌」↔「Karina」) 둘 다 버린다. 이미 알려진 표기와 어긋나 버려질 표기는 세지 않는다
    (「Rika → 리카」면 「라키」·「리키」만 버려지고 「리카」는 남는다)."""
    two_names = masked_name_surfaces([_korean_only("브루노")], 60, cast_members=_cast("Bruno", "Braun"))
    one_name = masked_name_surfaces([_korean_only("브루노")], 60, cast_members=_cast("Bruno"))
    yuji = ("Yuuji Itadori", "Yuji Itadori", "Itadori Yuji")
    spelled = masked_name_surfaces([_korean_only("이타도리 유지")], 60, cast_members=_cast(*yuji))
    assert two_names.korean_anchors == ()
    assert one_name.korean_anchors == (("브루노", ("Bruno",), ()),)
    assert spelled.korean_anchors == (("이타도리 유지", yuji, ()),)
    karina = _cast("Karina")
    shared = masked_name_surfaces([_korean_only("카르네"), _korean_only("카이렌")], 60, cast_members=karina)
    assert shared.korean_anchors == ()
    # 한쪽이 먼저 공개돼도 남은 쪽이 그 이름을 차지하지 않는다.
    revealed = NamePolicyRow(anime_id=3, name_key="카이렌", surface="카이렌", reveal_start=5,
                             source=NameSource.ROSTER, surfaces=("카이렌",))
    later = masked_name_surfaces([_korean_only("카르네"), revealed], 60, cast_members=karina)
    assert later.korean_anchors == ()
    # 원피스 실데이터 꼴 — 글로서리 「Rika → 리카」는 레지스트리 행에 이어지고 명단 행 「리카」는 원어 없이
    # 남는다.
    rika = [_glossary("21:character:rika", "Rika", "리카")]
    registry = NamePolicyRow(anime_id=21, name_key="21:character:rika", surface="Rika", reveal_start=2,
                             source=NameSource.REGISTRY, surfaces=("Rika",))
    rows = [registry, _korean_only("리카", 21), _korean_only("라키", 21), _korean_only("리키", 21)]
    assert masked_name_surfaces(rows, 1, glossary_rows=rika, cast_members=_cast("Rika")).korean_anchors == (
        ("리카", ("Rika",), ()),
    )


def test_anchor_windows_are_remembered_per_name_list() -> None:
    """뷰마다 같은 명단 표기를 같은 이름 목록과 다시 맞대지 않는다 — 첫 호출 뒤에는 짝 대조 기억을 비워도
    다른 회차 경계의 호출이 짝을 하나도 다시 맞대지 않고 같은 닻을 낸다."""
    from pipeline.process import romanize

    rows = [_korean_only("레이븐", 13), _korean_only("버커니어", 13)]
    cast = _cast("Raven", "Buccaneer", "Olivier Mira Armstrong")
    first = masked_name_surfaces(rows, 36, cast_members=cast)
    romanize.transliterates_token_for_token.cache_clear()
    again = masked_name_surfaces(rows, 40, cast_members=cast)
    assert romanize.transliterates_token_for_token.cache_info().misses == 0
    assert again.korean_anchors == first.korean_anchors == (
        ("레이븐", ("Raven",), ()),
        ("버커니어", ("Buccaneer",), ()),
    )


def test_an_anchor_does_not_release_a_notation_the_translation_restored_from_a_mask() -> None:
    """닻은 소리 대응일 뿐이라 소리만 비슷한 다른 인물이 닻일 수 있다(진격거 실데이터: 「마레인」↔출연 목록
    「Marlene」). 원문이 가린 자리([???])를 번역기가 그 한국어 표기로 되살렸는데 같은 문자열이 그 인물을
    부르면 닻이 되살린 표기를 풀어 줬다. 원문의 가림 토큰보다 번역에 적게 남은 문자열에서는 닻으로 풀지
    않는다 — 원문에 가림이 없거나(「Lieutenant General Raven」→「레이븐 중장」) 번역이 토큰을 다 옮겼으면
    종전대로 푼다. 토큰을 다른 꼴로 적은 번역도 덜 옮긴 것으로 센다."""
    rows = [_korean_only("마레인"), _korean_only("레이븐", 13)]
    masked = masked_name_surfaces(rows, 60, cast_members=_cast("Marlene", "Raven"))
    assert dict((s, names) for s, names, _ in masked.korean_anchors) == {
        "마레인": ("Marlene",), "레이븐": ("Raven",)
    }
    restored = "Marlene watches the [???] warriors slip past the Wall."
    reshaped = "Marlene follows the [???] spies."
    kept = "Marlene and [???] fight side by side."
    raven = "Olivier Armstrong vs. Lieutenant General Raven"
    raven_kept = "[???] and Lieutenant General Raven hold the fort."
    raven_other = "[???] betrays Lieutenant General Raven."
    pairs = [
        (restored, "마를렌은 마레인 전사들이 벽을 넘어가는 것을 지켜본다."),
        (reshaped, "마를렌은 ??? 마레인 첩자들을 뒤쫓는다."),
        (kept, "마레인과 [???]가 나란히 싸운다."),
        (raven, "올리비에 암스트롱 vs 레이븐 중장"),
        (raven_kept, "[???]와 레이븐 중장이 요새를 지킨다."),
        (raven_other, "킴블리가 레이븐 중장을 배신한다."),
    ]
    core = " ".join(text for text, _ in pairs)
    assert translation_name_leaks(pairs, masked, core, _src("Eren trains with the Scouts.")) == {
        restored: ("마레인",), reshaped: ("마레인",), raven_other: ("레이븐",)
    }


def test_a_notation_restored_from_a_mask_is_retranslated_and_masked_if_it_stays() -> None:
    """번역 층 전체로 — 원문이 가린 자리를 번역이 닻 붙은 한국어 표기로 되살렸으면 재번역하고, 그래도 남으면
    가리고 검수 신호를 세운다(영어 뷰가 가린 이름이 한국어 뷰에만 게시되지 않는다)."""
    masked = masked_name_surfaces([_korean_only("마레인")], 60, cast_members=_cast("Marlene"))
    en = f"Marlene watches the {MASK_TOKEN} warriors slip past the Wall."
    restored = "마를렌은 마레인 전사들이 벽을 넘어가는 것을 지켜본다."
    lane, _ = _clue_lane(masked, {en: restored}, _src("Eren trains."))

    result = run_lane(_clue(en), lane)

    assert result.view["clue"][0]["title"] == f"마를렌은 {MASK_TOKEN} 전사들이 벽을 넘어가는 것을 지켜본다."
    assert (result.masking_fallback, result.masked_surfaces) == (True, ("마레인",))
    assert lane.retranslation_memo.calls == 1


def test_a_korean_only_name_named_by_its_original_spends_no_retranslation_and_masks_nothing() -> None:
    """번역 층 전체로 — 원문이 부른 이름의 한국어 표기는 재번역 1콜도, [???]도, 검수 신호도 만들지 않는다."""
    raven = masked_name_surfaces([_korean_only("레이븐", 13)], 36, cast_members=_cast("Raven"))
    en = "Olivier Armstrong defeats Lieutenant General Raven."
    lane, _ = _clue_lane(raven, {en: "올리비에 암스트롱이 레이븐 중장을 쓰러뜨린다."}, _src("Ed arrives."))

    result = run_lane(_clue(en), lane)

    assert result.view["clue"][0]["title"] == "올리비에 암스트롱이 레이븐 중장을 쓰러뜨린다."
    assert (result.masking_fallback, result.masked_surfaces) == (False, ())
    assert count_mask_tokens(result.view) == 0 and lane.retranslation_memo.calls == 0


def test_cast_names_for_reads_real_names_and_aliases_but_not_identity_aliases() -> None:
    """닻 재료는 출연 목록의 본명·별칭 라틴 이름이다 — 본명이 아닌 것은 별칭으로 따로 적고, 정체 별칭은 싣지
    않고, 출연 목록이 없는 저장소는 빈 값이다."""
    member = SimpleNamespace(
        entity_ref="13:character:raven",
        name_full="Raven",
        alt_names=("General Raven", "레이븐"),
        alt_spoiler_names=("Homunculus Agent",),
    )
    korean = SimpleNamespace(
        entity_ref="13:character:x", name_full="레이븐", alt_names=(), alt_spoiler_names=()
    )
    expected = (CastNames("13:character:raven", ("Raven", "General Raven"), ("General Raven",)),)
    repo = SimpleNamespace(character_cast=lambda anime_id: [member, korean])
    assert mat_node.cast_names_for(repo, 13) == expected
    assert mat_node.cast_names_for(SimpleNamespace(), 13) == ()


def test_retranslation_fixes_and_writes_shared_cache_only_without_name_variant() -> None:
    cache = _Cache({SRC: LEAK})
    loc = _Localizer([CLEAN])
    lane = _lane(loc, cache)
    out, residual = _retranslate_unsourced_names(
        _first(), {"t": SRC}, lane, core_text=SRC, protected=frozenset()
    )
    assert residual == () and out.payload == {"t": CLEAN} and len(loc.calls) == 1
    assert any("고유명" in note for _, note in loc.calls[0]["repair_notes"])
    # 원문에 묶음 토큰 'Titan'(일반어 아님)이 있다 — 변형이 있다고 보고 공유 캐시에 쓰지 않는다.
    assert cache.get(SRC) == LEAK and lane.retranslation_memo.clean[SRC] == CLEAN
    giant = "A 60-meter giant breaches Wall Maria."
    cache2 = _Cache({giant: LEAK})
    lane2 = _lane(_Localizer([CLEAN], source=giant), cache2)
    _retranslate_unsourced_names(
        _first(LEAK, giant), {"t": giant}, lane2, core_text=giant, protected=frozenset()
    )
    assert cache2.get(giant) == CLEAN


def test_a_retranslation_that_mixes_in_a_foreign_script_is_kept_but_not_shared() -> None:
    """이름은 뺐지만 외국 문자가 섞인 재번역 — 가리지 않고 그대로 쓰되(검수 지적은 조립이 올린다) 공유
    캐시에는 안 쓴다. 쓰면 같은 원문을 쓰는 모든 뷰가 그 섞임을 물려받는다."""
    giant = "A 60-meter giant breaches Wall Maria."
    mixed = "60미터에 달하는 আট 거인이 월 마리아를 돌파한다."
    cache = _Cache({giant: LEAK})
    lane = _lane(_Localizer([mixed], source=giant), cache)

    out, residual = _retranslate_unsourced_names(
        _first(LEAK, giant), {"t": giant}, lane, core_text=giant, protected=frozenset()
    )

    assert residual == () and out.payload == {"t": mixed}  # 가림 없음
    assert cache.get(giant) == LEAK  # 공유 캐시는 번역기가 쓴 첫 번역 그대로
    assert _lane_cache(lane).get(giant) == mixed  # 이 빌드 안에서만 메모 번역을 쓴다


def test_retranslation_of_string_with_name_variant_is_not_cached() -> None:
    src = "Keith Sadies asks Eren about the Colossal Titan."
    leak = "키스 샤디스가 초대형 거인에 대해 묻는다."
    clean = "키스 샤디스가 거대한 거인에 대해 묻는다."
    masked = MaskedSurfaces(prose=COLOSSUS, groups=(COLOSSUS,))
    assert mentions_group_variant(src, MASKED, ["초대형 거인"])
    cache = _Cache({src: leak})
    lane = _lane(_Localizer([clean], source=src), cache, masked=masked)
    out, residual = _retranslate_unsourced_names(
        _first(leak, src), {"t": src}, lane, core_text="Keith asks Eren about it.", protected=frozenset()
    )
    assert residual == () and out.payload == {"t": clean}
    assert cache.get(src) == leak  # 공유 캐시는 그대로 — 공개 뒤 경계가 이름 없는 번역을 물려받지 않는다
    assert _lane_cache(lane).get(src) == clean  # 이 빌드 안에서는 메모 번역을 쓴다


def test_residual_is_not_cached_and_reruns_in_same_build_make_no_more_calls() -> None:
    cache = _Cache({SRC: LEAK})
    loc = _Localizer([LEAK, LEAK, LEAK])
    lane = _lane(loc, cache)
    for _ in range(3):  # 메인 레인·하네스 수리 라운드 — 같은 빌드에서 run_lane이 다시 돈다
        _, residual = _retranslate_unsourced_names(
            _first(cache.get(SRC)), {"t": SRC}, lane, core_text=SRC, protected=frozenset()
        )
        assert residual == ("초대형 거인",)
    assert len(loc.calls) == 1 and lane.retranslation_memo.calls == 1
    assert cache.get(SRC) == LEAK  # 재번역 결과(잔존)는 쓰지 않는다 — 캐시의 값은 번역기가 쓴 첫 번역


def test_no_source_wiring_means_no_extra_call() -> None:
    loc = _Localizer([])
    lane = _lane(loc, source=None)
    first = _first()
    out, residual = _retranslate_unsourced_names(first, {}, lane, core_text=SRC, protected=frozenset())
    assert out is first and residual == () and loc.calls == []


def test_memo_does_not_block_repair_round_eviction() -> None:
    """수리 라운드가 심판 지적으로 원문을 캐시에서 비우면 메모 번역을 내지 않는다(재번역 지목이 이긴다)."""
    src = "Keith Sadies asks Eren about the Colossal Titan."
    masked = MaskedSurfaces(prose=COLOSSUS, groups=(COLOSSUS,))
    cache = _Cache({src: "누출 번역 초대형 거인"})
    lane = _lane(_Localizer(["고친 번역"], source=src), cache, masked=masked)
    _retranslate_unsourced_names(
        _first("누출 번역 초대형 거인", src), {"t": src}, lane, core_text="Keith asks.", protected=frozenset()
    )
    assert _lane_cache(lane).get(src) == "고친 번역"
    evicted = SimpleNamespace(**{**vars(lane), "cache": _Cache({})})  # 수리 라운드 캐시(지목 원문 비움)
    assert _lane_cache(evicted).get(src) is None


def test_source_names_parallel_groups_carry_readings_and_linked_glossary() -> None:
    roster = NamePolicyRow(
        anime_id=3, name_key="초대형 거인", surface="초대형 거인", reveal_start=4, source=NameSource.ROSTER,
        surfaces=("Colossus Titan", "초대형 거인"), readings=("Colossus Titan", "超大型の巨人"),
    )
    glossary = [_glossary("3:term:colossaltitan", "Colossal Titan", "초대형 거인")]
    masked = masked_name_surfaces([roster], 2, glossary_rows=glossary)
    index = next(i for i, g in enumerate(masked.groups) if "초대형 거인" in g)
    assert set(masked.source_names[index]) == {"Colossus Titan", "Colossal Titan"}
    assert masked.grounded_in("Nothing here.").source_names == masked.source_names


# ── 능력·전투 레지스트리 행 — N 이하 원천이 이름으로 부른 것만 가리지 않는다 ─────────────────────
def _row(key, surfaces, reveal, source=NameSource.REGISTRY):
    return NamePolicyRow(anime_id=3, name_key=key, surface=surfaces[0], reveal_start=reveal, source=source,
                         surfaces=tuple(surfaces))


COORD = _row("3:ability:the-coordinate", ["The Coordinate"], 37)
THROW = _row("3:ability:titan-throwing", ["Titan Throwing"], 36)
HISTORIA = _row("3:character:historia-reiss", ["Historia Reiss"], 38)


def test_sourced_ability_row_is_not_masked_and_its_korean_notation_follows() -> None:
    ep35 = _src("Rod Reiss wants the Coordinate back.\nHistoria Reiss hears it.")
    glossary = [_glossary("3:ability:the-coordinate", "The Coordinate", "좌표")]
    masked = masked_name_surfaces([COORD, THROW, HISTORIA], 35, glossary_rows=glossary, name_source=ep35)
    assert "The Coordinate" not in masked.prose and "좌표" not in masked.prose
    assert "Titan Throwing" in masked.prose  # 원천에 없는 능력명은 종전대로 가린다
    assert "Historia Reiss" in masked.prose  # 인물 행은 원천 등장만으로 풀지 않는다
    before = masked_name_surfaces([COORD, THROW, HISTORIA], 35, glossary_rows=glossary)
    assert "The Coordinate" in before.prose and "좌표" in before.prose  # 원천 미배선 = 종전 그대로


def test_a_pinned_later_ability_name_stays_masked_even_when_the_source_called_it() -> None:
    """어드민이 능력 이름 공개를 40화로 늦춰 고정했다(근거 manual) — 35화 원천이 그 이름을 불렀어도 풀지 않고,
    이어진 한국어 표기도 가린다. 고정이 없으면 종전대로 원천 호출이 푼다."""
    ep35 = _src("Rod Reiss wants the Coordinate back.\nHistoria Reiss hears it.")
    glossary = [_glossary("3:ability:the-coordinate", "The Coordinate", "좌표")]
    pinned = dataclasses.replace(COORD, reveal_start=40, reveal_basis="manual")

    masked = masked_name_surfaces([pinned], 35, glossary_rows=glossary, name_source=ep35)

    assert "The Coordinate" in masked.prose and "좌표" in masked.prose
    auto = dataclasses.replace(pinned, reveal_basis="registry")
    released = masked_name_surfaces([auto], 35, glossary_rows=glossary, name_source=ep35)
    assert "The Coordinate" not in released.prose


def test_quoted_ability_name_in_source_counts_as_called() -> None:
    """진격거 35화 원천 'not the "Coordinate" they are searching for' — 따옴표로 부른 명칭은 불린 것이다."""
    ep34 = _src("Eren and the others hide in the forest.")
    ep35 = _src("Eren and the others hide in the forest.",
                'It will be easier if Eren is not the "Coordinate" they are searching for.')
    assert "The Coordinate" in masked_name_surfaces([COORD], 34, name_source=ep34).prose
    assert "The Coordinate" not in masked_name_surfaces([COORD], 35, name_source=ep35).prose


def test_single_common_word_name_needs_a_name_shaped_use_in_source() -> None:
    """한 낱말 일반어 명칭은 보통명사 등장만으로 풀리지 않는다(「a strange resonance」는 기술명이 아니다)."""
    reso = _row("113415:ability:resonance", ["Resonance"], 3)
    hard = _row("3:ability:hardening", ["Hardening"], 20)
    for plain in ("A strange resonance of cursed energy fills the room.", "Resonance fills the room.",
                  "His skin keeps hardening. Hardening spreads."):
        masked = masked_name_surfaces([reso, hard], 2, name_source=_src(plain))
        assert {"Resonance", "Hardening"} <= set(masked.prose), plain
    named = _src("Nobara uses her Resonance technique.")
    assert "Resonance" not in masked_name_surfaces([reso], 2, name_source=named).prose
    quoted = _src("Reiner calls it 'hardening' and nothing more.")
    assert "Hardening" not in masked_name_surfaces([hard], 2, name_source=quoted).prose
    coord_plain = _src("They coordinate the attack. The coordinate of the wall is marked.")
    assert "The Coordinate" in masked_name_surfaces([COORD], 30, name_source=coord_plain).prose


def test_ability_row_needs_whole_name_not_just_common_head() -> None:
    src = _src("The Titans throw rocks at the wall.")
    assert "Titan Throwing" in masked_name_surfaces([THROW], 20, name_source=src).prose
    heat = _row("3:ability:colossal-titan-intense-heat-release", ["Colossal Titan intense heat release"], 4)
    ep3 = _src("Keith Sadies presses Eren for details of the Colossal Titan.")
    assert "Colossal Titan intense heat release" in masked_name_surfaces([heat], 3, name_source=ep3).prose


def test_only_the_sourced_surface_of_a_merged_row_is_released() -> None:
    """병합으로 별칭이 여럿 붙은 행 — 원천이 부른 표면만 풀고 다른 별칭·한국어 표기는 계속 가린다."""
    row = _row("3:ability:the-coordinate", ["The Coordinate", "Founder's Power"], 37)
    names = [SimpleNamespace(entity_id=row.name_key, owner_id=row.name_key, surface="The Coordinate",
                             source_surface="The Coordinate", reveal_episode=37, is_person=False,
                             alias_of=None)]
    glossary = [_glossary(row.name_key, "The Coordinate", "좌표")]
    masked = masked_name_surfaces([row], 35, entity_names=names, glossary_rows=glossary,
                                  name_source=_src('Eren is not the "Coordinate".'))
    assert "The Coordinate" not in masked.prose
    assert "Founder's Power" in masked.prose and "좌표" in masked.prose


def test_revealed_rows_are_not_searched_and_judgments_are_remembered(monkeypatch) -> None:
    calls: list[str] = []
    real = sn.sourced

    def _count(surface, *a, **k):
        calls.append(surface)
        return real(surface, *a, **k)

    monkeypatch.setattr(sn, "sourced", _count)
    ep = _src('Eren is not the "Coordinate". Titans throw.')
    revealed = _row("3:ability:revealed-power", ["Revealed Power"], 10)  # 경계 35에서 이미 공개 — 검색 안 함
    for _ in range(3):  # 같은 경계의 뷰 여러 장(조립·판별·번역 조립)
        masked_name_surfaces([COORD, THROW, revealed], 35, name_source=ep)
    assert "Revealed Power" not in calls
    assert calls.count("The Coordinate") == 1


def test_name_source_for_memoizes_per_repo_and_is_cleared_at_plan_boundary() -> None:
    reads: list[int] = []

    class _Repo:
        def name_source_prose(self, anime_id):
            reads.append(anime_id)
            return [(1, "A Titan."), (2, 'The "Coordinate" is sought.')]

        def character_cast(self, anime_id):
            return []

    repo = _Repo()
    assert name_source_for(repo, 3, 1) is name_source_for(repo, 3, 1)
    assert name_source_for(repo, 3, 2).calls_as_name("The Coordinate")
    assert not name_source_for(repo, 3, 1).calls_as_name("The Coordinate")
    assert reads == [3]
    invalidate_cast_gate_cache(repo)
    name_source_for(repo, 3, 2)
    assert reads == [3, 3]
    assert name_source_for(SimpleNamespace(), 3, 1) is None
    assert mat_node._NAME_SOURCE_MEMO.get(repo) is not None


# ── 재번역 뒤 잔존 — 찾은 자리를 그대로 가리고, 실제로 가렸을 때만 신호 ─────────────────────────
def _clue_lane(masked: MaskedSurfaces, table: dict[str, str], source) -> tuple[LanePipeline, FixtureLlm]:
    llm = FixtureLlm(table=table)
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=1, lang="ko", resolver=None,
        ctx=ProjectionContext(anime_title="t"), glossary=(), masked_surfaces=masked,
        localizer=Localizer(llm, model="gemini-3.5-flash"), cache=None, name_source=source,
    )
    return lane, llm


def _clue(text: str) -> dict:
    return {"clue": [{"title": text, "seasonNumber": 1, "episodeNumber": 1, "description": text}]}


def test_an_ordinary_word_in_the_translation_spends_no_retranslation_and_raises_no_signal() -> None:
    source = _src("Yuji fights a cursed spirit at the school.")
    for latin, ko, en, text in (
        ("Eldian", "엘디아인", "The population fell.", "그곳은 엘디아. 인구가 줄었다."),
        ("Miracle Worker", "기적", "It was miraculous.", "기적같은 일이었다."),
        ("Maiden", "마이", "Minus one.", "마이너스 하나."),
    ):
        masked = MaskedSurfaces(prose=(latin, ko), groups=((latin, ko),))
        lane, _ = _clue_lane(masked, {en: text}, source)
        result = run_lane(_clue(en), lane)
        assert result.ok, text
        assert (result.masking_fallback, result.masked_surfaces) == (False, ()), text
        assert count_mask_tokens(result.view) == 0 and lane.retranslation_memo.calls == 0, text


def test_a_residual_name_is_masked_where_it_was_found_and_only_then_signals() -> None:
    """재번역 뒤에도 남은 이름 — 서술격이 붙은 자리(「히스토리아 레이스임을」)는 치환 축이 못 본다. 찾은
    축으로 가리지 않으면 신호만 켜지고 이름은 게시된다. 가린 자리가 있어야 신호가 서고, 신호가 서면 가린
    표면이 있다."""
    masked = MaskedSurfaces(
        prose=("Historia Reiss", "히스토리아 레이스"), groups=(("Historia Reiss", "히스토리아 레이스"),)
    )
    en = "She reveals her true name."
    leaked = "그녀는 자신이 히스토리아 레이스임을 밝힌다."
    assert mask_text(leaked, ["히스토리아 레이스"]) == (leaked, [])  # 치환 축만으로는 못 가린다
    lane, _ = _clue_lane(masked, {en: leaked}, _src("Yuji fights a cursed spirit at the school."))

    result = run_lane(_clue(en), lane)

    expected = f"그녀는 자신이 {MASK_TOKEN}임을 밝힌다."
    assert result.view["clue"][0]["title"] == expected
    assert result.view["clue"][0]["description"] == expected
    assert result.masked_surfaces == ("히스토리아 레이스",)
    assert result.masking_fallback is True
    assert lane.retranslation_memo.calls == 1
    # 수리 좌표(게이트 뒤 대응표)도 같은 자리를 가린다 — 심판 인용이 원문으로 되돌아간다.
    assert dict(result.rendered)[en] == expected


def test_a_residual_that_masks_nothing_in_the_published_view_raises_no_signal(monkeypatch) -> None:
    """잔존 목록이 있어도 게시본에서 실제로 가린 자리가 없으면 신호를 세우지 않는다 — 「마스킹 폴백 참인데
    [???] 0개」인 뷰는 회차 일괄 승인에서 근거 없이 빠진다."""
    masked = MaskedSurfaces(prose=("Hanami", "하나미"), groups=(("Hanami", "하나미"),))
    en = "A cursed spirit appears."
    lane, _ = _clue_lane(masked, {en: "저주령이 나타난다."}, _src("Yuji fights a cursed spirit."))
    monkeypatch.setattr(mat_node, "_retranslate_unsourced_names", lambda loc, *a, **k: (loc, ("하나미",)))

    result = run_lane(_clue(en), lane)

    assert (result.masking_fallback, result.masked_surfaces) == (False, ())
    assert count_mask_tokens(result.view) == 0


def test_word_axis_masking_replaces_exactly_what_the_leak_check_found() -> None:
    """찾기와 가리기가 같은 매처다 — 낱말 축이 찾은 표면은 가려지고, 찾지 않은 보통 낱말은 남는다."""
    surfaces = ["히스토리아 레이스", "트로스트구", "조사병단", "마레", "우도", "마이", "하나미"]
    for text in (
        "자신이 히스토리아 레이스임을 밝힌다.", "트로스트 구의 문이 막힌다.", "조사병단원이 떠난다.",
        "옐레나는 반마레 의용병을 이끈다.", "그것은 우도다.", "마이너스 하나.", "하나 미만이 남는다.",
        "신념으로 그의 계획을 따른다. 그런 경우도 있다.",
    ):
        found = set(present_surfaces(text, surfaces, strict=False, word=True))
        out, masked = mask_word_text(text, surfaces)
        assert set(masked) == found, text
        assert (MASK_TOKEN in out) == bool(found), text
        assert present_surfaces(out, surfaces, strict=False, word=True) == [], text


# ── 일반어 한 낱말 명칭의 번역 표기 — 원문이 그 낱말을 썼으면 원문 낱말의 번역이다 ──────────────────
MIRACLES = NamePolicyRow(anime_id=8, name_key="8:ability:miracles", surface="Miracles", reveal_start=41,
                         source=NameSource.REGISTRY, surfaces=("Miracles",))
RUMBLING = NamePolicyRow(
    anime_id=3, name_key="3:ability:the-rumbling", surface="The Rumbling", reveal_start=59,
    source=NameSource.REGISTRY, surfaces=("The Rumbling",),
)


def test_a_common_word_notation_is_released_only_after_retranslation_where_its_string_uses_the_word() -> None:
    """능력 「Miracles」의 한국어 표기 「기적」 — 그 문자열의 원문이 「a miracle」·「miraculously」를 쓰면
    원문 낱말의 번역이다. 지우면 「[???]적으로 살아남았다」가 된다(운영 주술회전). 첫 판정은 누출로 보고
    재번역을 한 번 돌리며(공유 캐시로 넘어온 공식 표기를 고치는 기회), 재번역 뒤 잔존 판정(`release`)에서만
    뺀다. 원문이 그 낱말을 안 쓴 문자열은 잔존 판정에서도 누출이다. 「기적적으로」(보통 명사 + 「-적」)는
    아예 세지 않는다."""
    glossary = [_glossary("8:ability:miracles", "Miracles", "기적", is_person=False)]
    masked = masked_name_surfaces([MIRACLES], 20, glossary_rows=glossary)
    assert "기적" in masked.prose  # 가림 목록은 그대로다
    assert masked.common_notations == (("기적", (("Miracles",),)),)
    used = "Surviving felt like a miracle to his friends."
    ko = "살아남은 것은 친구들에게 기적처럼 느껴졌다."
    source = _src("Yuji trains.")
    assert translation_name_leaks([(used, ko)], masked, used, source) == {used: ("기적",)}
    assert translation_name_leaks([(used, ko)], masked, used, source, release=True) == {}
    adverb = "Yuji miraculously suppresses Sukuna."
    pairs = [(adverb, "유지는 기적적으로 스쿠나를 억누른다.")]
    assert translation_name_leaks(pairs, masked, adverb, source) == {}
    unused = "His survival stunned his friends."
    pairs = [(unused, ko)]
    assert translation_name_leaks(pairs, masked, unused, source, release=True) == {unused: ("기적",)}


def test_a_term_rendered_from_a_description_is_still_a_leak() -> None:
    """원문이 그 낱말을 안 쓰고 서술만 했는데 번역이 공식 번역명을 쓰면 누출이다(「땅울림」·「경질화」). 인물
    이름은 일반어와 겹쳐도(「Hope」) 원문 낱말로 보지 않는다."""
    hardening = NamePolicyRow(
        anime_id=3, name_key="3:ability:hardening", surface="Hardening", reveal_start=20,
        source=NameSource.REGISTRY, surfaces=("Hardening",),
    )
    hope = NamePolicyRow(anime_id=3, name_key="3:character:hope", surface="Hope", reveal_start=20,
                         source=NameSource.REGISTRY, surfaces=("Hope",))
    glossary = [
        _glossary("3:ability:the-rumbling", "The Rumbling", "땅울림", is_person=False),
        _glossary("3:ability:hardening", "Hardening", "경질화", is_person=False),
        _glossary("3:character:hope", "Hope", "호프"),
    ]
    masked = masked_name_surfaces([RUMBLING, hardening, hope], 10, glossary_rows=glossary)
    described = "The walls begin to march and Annie's skin turns to crystal. There is still hope."
    ko = "벽이 행진하며 땅울림이 시작되고 애니는 경질화로 몸을 감싼다. 아직 호프가 있다."
    leaks = translation_name_leaks([(described, ko)], masked, described, _src("Eren trains."), release=True)
    assert set(leaks[described]) == {"땅울림", "경질화", "호프"}
    rumbling = "A low rumbling shakes the ground."
    pairs = [(rumbling, "낮은 땅울림이 땅을 흔든다.")]
    assert translation_name_leaks(pairs, masked, rumbling, _src("x"), release=True) == {}


def test_a_common_word_in_another_string_of_the_view_does_not_release_a_leak() -> None:
    """원문 낱말 판정은 **그 표기가 나온 문자열의** 원문으로 한다 — 다른 문자열의 「rumbles」가 서술
    「march across the world」를 옮긴 「땅울림」 누출을 풀면 안 된다."""
    glossary = [_glossary("3:ability:the-rumbling", "The Rumbling", "땅울림", is_person=False)]
    masked = masked_name_surfaces([RUMBLING], 50, glossary_rows=glossary)
    first = "The ground rumbles as the Armored Titan charges."
    second = "Eren reveals that the Titans inside the walls could one day march across the world."
    pairs = [
        (first, "갑옷 거인이 돌진하자 땅이 울린다."),
        (second, "에렌은 벽 속 거인들이 언젠가 땅울림을 일으킬 수 있다고 밝힌다."),
    ]
    core = f"{first}\n{second}"
    leaks = translation_name_leaks(pairs, masked, core, _src("Eren trains."), release=True)
    assert leaks == {second: ("땅울림",)}


def test_a_common_word_releases_only_its_own_notation_not_the_rest_of_its_group() -> None:
    """원문 낱말 해제는 표기 단위다 — 일반어 「Purple」의 번역 「자색」이 풀려도 같은 묶음의 고유 표기
    「허식 「자색」」은 누출로 남고, 남은 이름을 가릴 때 보통 낱말 「자색」까지 넓혀 지우지 않는다."""
    group = ("Hollow Technique: Purple", "Purple", "자색", "허식 「자색」")
    masked = MaskedSurfaces(
        prose=group, groups=(group,),
        common_notations=(("자색", (("Purple",),)), ("허식 「자색」", (("Hollow", "Technique", "Purple"),))),
    )
    en = "Gojo unleashes an imaginary mass. A purple glow fills the sky."
    ko = "고죠가 허식 「자색」을 날린다. 하늘이 자색으로 물든다."
    leaks = translation_name_leaks([(en, ko)], masked, en, _src("Yuji trains."), release=True)
    assert leaks == {en: ("허식 「자색」",)}
    assert mat_node.leak_group_surfaces(masked, leaks[en]) == ("허식 「자색」",)


def test_a_natural_translation_of_a_source_word_survives_retranslation_unmasked() -> None:
    """원문 「a miracle」을 옮긴 「기적처럼」 — 첫 판정은 누출로 보고 한 번 재번역하지만, 재번역도 맞는
    번역이라 그대로 남으면 잔존 판정이 원문 낱말의 번역으로 보고 가리지 않는다. 신호도 서지 않는다."""
    glossary = [_glossary("8:ability:miracles", "Miracles", "기적", is_person=False)]
    masked = masked_name_surfaces([MIRACLES], 20, glossary_rows=glossary)
    en = "Surviving felt like a miracle to his friends."
    ko = "살아남은 것은 친구들에게 기적처럼 느껴졌다."
    lane, _ = _clue_lane(masked, {en: ko}, _src("Yuji trains."))

    result = run_lane(_clue(en), lane)

    assert result.view["clue"][0]["title"] == ko
    assert (result.masking_fallback, result.masked_surfaces) == (False, ())
    assert lane.retranslation_memo.calls == 1


def test_a_multiword_term_counts_with_the_compound_forms_it_takes() -> None:
    """여러 낱말 용어 표기는 고유한 합성 명칭이라 이름 뒤에 붙는 보조사·명사 음절도 이름의 등장이다
    (「사멸회유편」·「영역 전개마다」·「주령조술사」). 보통 낱말과 겹치는 꼴(「초능력자」)은 여전히 아니다."""
    groups = (
        ("Culling Game", "사멸회유"),
        ("Domain Expansion", "영역 전개"),
        ("Cursed Spirit Manipulation", "주령조술"),
    )
    masked = MaskedSurfaces(
        prose=tuple(s for g in groups for s in g), groups=groups,
        common_notations=(
            ("사멸회유", (("Culling", "Game"),)), ("영역 전개", (("Domain", "Expansion"),)),
            ("주령조술", (("Cursed", "Spirit", "Manipulation"),)),
        ),
    )
    core = "The next arc begins."
    nothing = _src("Yuji trains.")
    for text, surface in (
        ("다음은 사멸회유편이다.", "사멸회유"), ("결계마다 영역 전개마다 다르다.", "영역 전개"),
        ("그는 주령조술사였다.", "주령조술"),
    ):
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {core: (surface,)}, text


def test_a_common_word_term_counts_only_where_it_stands_as_a_word() -> None:
    """보통 낱말과 같은 용어 표기는 낱말로 선 자리(뒤에 조사·서술격)만 이름으로 센다 — 더 긴 낱말의 앞머리
    (「초능력자」·「프로파일링」)와 보통 명사 + 「하다」·「-적」(「공명하여」)은 그 낱말이다. 남은 이름을 가릴
    때도 같은 자리만 가린다(「전문 [???]자」로 본문을 깨지 않는다)."""
    psychic = ("Psychic Abilities", "초능력")
    resonance = ("Resonance", "공명")
    pro = ("Pro", "프로")
    masked = MaskedSurfaces(
        prose=(*psychic, *resonance, *pro), groups=(psychic, resonance, pro),
        common_notations=(
            ("공명", (("Resonance",),)), ("초능력", (("Psychic", "Abilities"),)), ("프로", (("Pro",),)),
        ),
    )
    core = "She works as a medium."
    nothing = _src("Okarun meets Momo.")
    for text in (
        "그녀는 전문 초능력자이자 영매다.",
        "상대가 방어해도 공명하여 피해를 준다.",
        "연구와 프로파일링을 통해",
    ):
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {}, text
    for text, surface in (
        ("초능력으로 싸운다.", "초능력"), ("공명이 일어난다.", "공명"), ("그는 프로였다.", "프로"),
    ):
        assert translation_name_leaks([(core, text)], masked, core, nothing) == {core: (surface,)}, text
    bounded = {"초능력": NOUN_RIGHT_PREFIXES}
    inside = "전문 초능력자이자 영매다."
    assert mask_word_text(inside, ["초능력"], bounded=bounded) == (inside, [])
    standing = mask_word_text("초능력으로 싸운다.", ["초능력"], bounded=bounded)
    assert standing == (f"{MASK_TOKEN}으로 싸운다.", ["초능력"])


def test_a_korean_only_roster_name_is_judged_through_a_titled_glossary_notation() -> None:
    """병기 없는 명단 행(「에비히」·「다흐 백작」)은 글로서리가 직함까지 옮긴 표기(「Ewig the Sage → 현자
    에비히」·「Graf Dach → 그라프 다흐」)의 낱말로 원어를 얻는다 — 원문이 「Ewig」·「Earl Dach」를 부르면
    번역 누출이 아니다(운영 프리렌: 영어 뷰는 이름을 보이는데 한국어 뷰만 [???]였다). 직함의 원어(「Sage」·
    「Graf」 — 발음이 「그라프」와 맞음)는 잇지 않는다. 원천이 아직 부르지 않았으면 종전대로 누출이다."""
    glossary = [
        _glossary("6:character:ewig", "Ewig the Sage", "현자 에비히"),
        _glossary("6:character:dach", "Graf Dach", "그라프 다흐"),
    ]
    rows = [_korean_only("에비히", 6), _korean_only("다흐 백작", 6)]
    masked = masked_name_surfaces(rows, 30, glossary_rows=glossary)
    assert _source_names_of(masked, "에비히") == {"Ewig"}
    assert _source_names_of(masked, "다흐 백작") == {"Dach"}
    core = "The sage's grimoire is found in Earl Dach's library."
    pairs = [(core, "현자 에비히의 마도서가 다흐 백작의 서고에서 발견된다.")]
    episodes = [
        *(["Frieren travels north."] * 26), "Ewig the Sage wrote of immortality.", "Earl Dach greets them.",
    ]
    corpus = SourceCorpus(list(enumerate(episodes, start=1)), {})
    assert translation_name_leaks(pairs, masked, core, corpus.upto(28)) == {}
    assert set(translation_name_leaks(pairs, masked, core, corpus.upto(26))[core]) == {"에비히", "다흐 백작"}


def test_a_residual_name_is_masked_in_every_notation_of_its_group() -> None:
    """남은 표기만 가리면 gate②의 표기 일관성 교체가 만든 등재 표기(「Armored Titan」→「갑주의 거인」)는
    그대로 게시된다. 그 묶음은 이 뷰에서 원천 밖으로 판정됐으므로 같은 묶음의 표기를 함께 가린다."""
    group = ("Armored Titan", "갑옷 거인", "갑주의 거인")
    masked = MaskedSurfaces(prose=group, groups=(group,))
    en = "A giant in armor charges at the wall."
    leaked = "갑옷 거인이 벽으로 돌진하고 Armored Titan이 문을 부순다."
    llm = FixtureLlm(table={en: leaked})
    lane = LanePipeline(
        block=BLOCK_CLUE_BOARD, boundary_n=1, lang="ko", resolver=None,
        ctx=ProjectionContext(anime_title="t"),
        glossary=(
            SimpleNamespace(
                entity_id="3:titan:armored", surface_en="Armored Titan", display_ko="갑주의 거인",
                is_person=False, is_superseded=False,
            ),
        ),
        masked_surfaces=masked, localizer=Localizer(llm, model="gemini-3.5-flash"), cache=None,
        name_source=_src("Eren trains."),
    )

    result = run_lane(_clue(en), lane)

    title = result.view["clue"][0]["title"]
    assert "갑옷 거인" not in title and "갑주의 거인" not in title and "Armored Titan" not in title, title
    assert result.masking_fallback is True


def test_a_versus_row_does_not_link_a_korean_only_name_to_another_name() -> None:
    """대결·사건 글로서리 행(「Jujutsu High Students vs. Hanami → 주술고전 학생들 vs 하나미」)은 남는 원어가
    여럿이라 어느 것이 「하나미」의 원어인지 모른다 — 잇지 않는다. 이으면 원천이 「Jujutsu」를 부른 것만으로
    숨은 「하나미」가 풀린다."""
    glossary = [
        _glossary(
            "8:battle:students-vs-hanami", "Jujutsu High Students vs. Hanami", "주술고전 학생들 vs 하나미",
            is_person=False,
        ),
        _glossary("8:battle:satozakura", "Yuji Itadori & Kento Nanami vs. Mahito",
                  "이타도리 유지·나나미 켄토 VS 마히토", is_person=False),
    ]
    rows = [_korean_only("하나미", 8), _korean_only("마히토", 8)]
    masked = masked_name_surfaces(rows, 5, glossary_rows=glossary)
    assert _source_names_of(masked, "하나미") <= {"Hanami"}
    assert "Yuji" not in _source_names_of(masked, "마히토")


def test_a_possessive_name_is_called_by_the_same_possessive_in_the_source() -> None:
    """이름 자신이 소유격을 품으면(「Turbo Granny's Curse」) 원천의 같은 소유격 등장이 그 이름을 부른다."""
    source = _src("Momo is caught by Turbo Granny's curse in the tunnel.")
    assert source.calls_as_name("Turbo Granny's Curse")
    # 굽은 작은따옴표 표기도 같은 이름이다(표면·원천 어느 쪽이든).
    assert source.calls_as_name("Turbo Granny’s Curse")
    assert _src("Momo is caught by Turbo Granny’s curse.").calls_as_name("Turbo Granny's Curse")


def test_a_descriptive_mention_does_not_call_a_possessive_name() -> None:
    assert not _src("Okarun is cursed by Turbo Granny.").calls_as_name("Turbo Granny's Curse")


def test_a_name_without_a_possessive_is_not_called_by_a_possessive_description() -> None:
    """표면이 소유격을 붙이지 않은 자리에서는 원천의 소유격을 받지 않는다 — 서술보다 이름이 먼저 열린다."""
    source = _src("Reiner's armor hardens as Levi's squad moves in.")
    assert not source.calls_as_name("Reiner Armor")
    assert not source.calls_as_name("Levi Squad")


def test_name_pattern_accepts_the_source_possessive_only_where_the_surface_has_one() -> None:
    pattern = sn.name_pattern("Turbo Granny's Curse")
    assert pattern is not None
    assert pattern.search(sn.fold_source("Turbo Granny's curse"))
    assert pattern.search(sn.fold_source("Turbo Granny curse"))
    assert not pattern.search(sn.fold_source("Turbo's Granny curse"))
    assert sn.possessive_marks("Turbo Granny’s Curse") == [False, True, False]
    assert sn.name_tokens("Turbo Granny’s Curse") == ["Turbo", "Granny", "Curse"]


def test_a_partial_token_run_keeps_the_possessive_mark_of_its_own_position() -> None:
    """칭호를 뗀 몸통 대조(「Keith's Squad」)도 표면이 소유격을 붙인 자리에서만 원천의 's를 받는다."""
    source = sn.fold_source("Keith's squad moves out at dawn.")
    assert sn.sourced("Commandant Keith's Squad", source)
    assert not sn.sourced("Commandant Keith Squad", source)


def test_the_group_variant_check_accepts_a_possessive_name_of_common_words() -> None:
    """누출 표면 묶음의 라틴 변형 대조도 소유격 이름을 그대로 맞춘다 — 낱말이 전부 일반어라 토큰
    대조로는 안 잡힌다."""
    masked = MaskedSurfaces(prose=("Turbo Granny's Curse", "터보 할멈의 저주"),
                            groups=(("Turbo Granny's Curse", "터보 할멈의 저주"),))
    assert mentions_group_variant("Turbo Granny's curse grips Momo.", masked, ["터보 할멈의 저주"])
    assert not mentions_group_variant("Turbo grips Granny's curse.", masked, ["터보 할멈의 저주"])


def test_a_curly_possessive_ability_name_the_source_called_is_released_on_the_masking_path() -> None:
    """굽은 작은따옴표 표면도 원천이 이름을 그대로 부르면 가림에서 풀린다(이어진 한국어 표기도)."""
    from pipeline.materialize.gates import masked_name_surfaces

    from tests.support.materialize import glossary

    key = "5:ability:turbo-grannys-curse"
    source = SourceCorpus([(1, "Okarun is hit by Turbo Granny's curse.")], {}).upto(1)
    for surface in ("Turbo Granny's Curse", "Turbo Granny’s Curse"):
        policy = [NamePolicyRow(anime_id=5, name_key=key, surface=surface, reveal_start=9,
                                source=NameSource.REGISTRY, surfaces=(surface,))]
        rows = [glossary(key, surface, display_ko="터보 할멈의 저주", anime_id=5, is_person=False)]
        ms = masked_name_surfaces(policy, 1, glossary_rows=rows, name_source=source)
        assert surface not in ms.prose and "터보 할멈의 저주" not in ms.prose
