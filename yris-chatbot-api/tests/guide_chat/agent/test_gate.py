"""출력 게이트(SPEC-FDH-12-chatbot-core §4.2 T-1~T-8) — 회차 · 미공개 이름 · 축자 · 문장 버퍼 · 인용 표지."""

from __future__ import annotations

import pytest
from app.guide_chat.agent.character_graph import Event, pair_korean
from app.guide_chat.gate import STOP, Gate, citations, forbidden

from tests.guide_chat.agent.support import stub_work


@pytest.mark.case(1)
@pytest.mark.parametrize(
    ("sentence", "why"),
    [
        ("38화에서 밝혀집니다.", "episode"),
        ("It is shown in episode 29.", "episode"),
        ("episode 29에서 드러납니다.", "episode"),
        ("ep 13에 나옵니다.", "episode"),
        ("시즌 2 3화에 나옵니다.", "episode"),  # 통산 15
        ("시즌 2 · 3화 줄거리에 따르면 그렇습니다.", "episode"),
        ("2기 3화에 나옵니다.", "episode"),
        ("S2E3에서 나옵니다.", "episode"),
        ("See Season 2, Episode 3.", "episode"),
        ("시즌 9 1화에 나옵니다.", "episode"),  # 회차 축에 없는 (시즌, 회차)
        ("시즌 1 12화에서 벽이 뚫립니다.", None),
        ("시즌 1 · 9화 줄거리에 따르면 단장은 에르빈 스미스입니다.", None),
        ("12화까지의 이야기에는 나오지 않습니다.", None),
        ("S1E12 is where it happens.", None),
        ("104기 훈련병단은 3화에 해산합니다.", None),
    ],
    ids=[
        "ko-38", "en-29", "en-in-ko", "ep-13", "season2-ep3", "season-dot", "gi", "s2e3", "season-en",
        "unknown-tuple", "season1-ep12", "season1-ep9", "ko-12", "s1e12", "cohort-number",
    ],
)  # fmt: skip
def test_gate_drops_only_sentences_citing_an_episode_past_the_boundary(
    sentence: str, why: str | None
) -> None:
    assert Gate(stub_work(), 12).reason(sentence) == why


@pytest.mark.case(2)
def test_gate_drops_a_name_revealed_later_and_passes_it_once_revealed() -> None:
    work = stub_work()
    korean, english = "히스토리아는 레이스 가문이다.", "Historia is a Reiss."
    at_12 = [Gate(work, 12).reason(s) for s in (korean, english, "여성형 거인이 나타납니다.")]
    at_29 = [Gate(work, 29).reason(s) for s in (korean, english, "여성형 거인이 나타납니다.")]
    known = Gate(work, 12).reason("조사병단의 단장은 에르빈 스미스이고 크리스타 렌즈는 훈련병입니다. [1]")
    assert (at_12, at_29, known) == (["name", "name", "name"], [None, None, None], None)


@pytest.mark.case(3)
def test_gate_exempts_every_surface_of_an_entity_the_user_named() -> None:
    work = stub_work()
    gate = Gate(work, 12, user_texts=["이전 질문", "히스토리아가 누구야?"])
    assert gate.feed("12화까지의 이야기에는 히스토리아가 나오지 않습니다.") + gate.flush() == [
        "12화까지의 이야기에는 히스토리아가 나오지 않습니다."
    ]
    assert gate.reason("Historia Reiss does not appear.") is None  # 같은 엔티티의 다른 언어 표면도
    assert gate.reason("여성형 거인도 나오지 않습니다.") == "name"  # 사용자가 쓰지 않은 이름은 그대로 막는다


@pytest.mark.case(5)
def test_gate_buffers_fragments_into_sentences_and_emits_only_the_passing_ones_in_order() -> None:
    gate = Gate(stub_work(), 12)
    out = []
    for piece in ("조사단장은 에르", "빈입니다. 히스토리아가 본명", "이에요. 그리고", " 끝입니다."):
        out += gate.feed(piece)
    out += gate.flush()
    assert out == ["조사단장은 에르빈입니다. ", "그리고 끝입니다."]
    assert gate.dropped == [("name", "히스토리아가 본명이에요.")]
    assert gate.kept == out


@pytest.mark.case(6)
def test_gate_emits_nothing_when_every_sentence_violates() -> None:
    gate = Gate(stub_work(), 12)
    out = gate.feed("히스토리아가 본명입니다. 38화에서 밝혀집니다.\n") + gate.flush()
    assert (out, gate.kept, [why for why, _ in gate.dropped]) == ([], [], ["name", "episode"])


@pytest.mark.case(7)
def test_gate_strips_citation_markers_from_emitted_sentences_and_collects_their_numbers() -> None:
    gate = Gate(stub_work(), 12)
    out = (
        gate.feed("단장은 에르빈입니다 [3]. [3] 그는 9화에 등장합니다. 벽은 세 겹입니다 [5, 3].")
        + gate.flush()
    )
    assert out == ["단장은 에르빈입니다. ", "그는 9화에 등장합니다. ", "벽은 세 겹입니다."]
    assert gate.cited == {3, 5}
    assert citations("a [1] b [2] c [1]") == {1, 2}


@pytest.mark.parametrize(
    ("answer", "shown"),
    [
        (
            "일행은 빠져나왔습니다. [3]에 따르면 10화 대사에서도 끌려갑니다.",
            "일행은 빠져나왔습니다. 10화 대사에서도 끌려갑니다.",
        ),
        ("에르빈은 [3]에 따르면 단장입니다.", "에르빈은 단장입니다."),
        ("[3, 5]에서는 벽이 세 겹입니다.", "벽이 세 겹입니다."),
        ("According to [3], the commander leads them.", "The commander leads them."),
        ("He is, according to [3], the commander.", "He is, the commander."),
    ],
    ids=["ko-head", "ko-middle", "ko-eseo", "en-head", "en-middle"],
)
def test_gate_drops_the_whole_phrase_when_a_citation_marker_is_used_as_a_word(
    answer: str, shown: str
) -> None:
    gate = Gate(stub_work(), 12)
    assert "".join(gate.feed(answer) + gate.flush()) == shown  # 표지만 떼면 조사나 'According to ,'만 남는다
    assert 3 in gate.cited


def test_gate_strips_markdown_bold_marks_from_emitted_sentences() -> None:
    gate = Gate(stub_work(), 12)
    assert gate.feed("힘의 이름은 **좌표**입니다 [1].") + gate.flush() == ["힘의 이름은 좌표입니다."]


def test_gate_turns_a_bracketed_source_note_into_parentheses() -> None:
    gate = Gate(stub_work(), 12)
    out = gate.feed("한네스는 죽었습니다 [2]. [시즌 1 · 12화 에피소드 내용]") + gate.flush()
    assert out == ["한네스는 죽었습니다. ", "(시즌 1 · 12화 에피소드 내용)"]
    assert gate.cited == {2}


@pytest.mark.case(7)
def test_gate_does_not_count_citations_of_a_dropped_sentence() -> None:
    gate = Gate(stub_work(), 12)
    gate.feed("단장은 에르빈입니다 [1]. 38화에 밝혀집니다 [2].\n")
    assert gate.cited == {1}


@pytest.mark.case(8)
def test_forbidden_surfaces_never_include_the_title_its_words_or_stopwords() -> None:
    surfaces = {s for s, _, _ in forbidden(stub_work(), 12)}
    gate = Gate(stub_work(), 12)
    assert "진격의 거인" not in surfaces  # 40화에 공개되는 용어지만 작품 제목이다
    assert surfaces & STOP == set()  # 「unknown soldier」의 토큰 · 「여성형 거인」의 「거인」
    assert {"unknown soldier", "여성형", "historia", "히스토리아"} <= surfaces
    assert gate.reason("진격의 거인 세계관에서 벽은 세 겹입니다.") is None
    assert gate.reason("거인이 벽을 넘었고 병사들이 맞섰습니다.") is None


@pytest.mark.case(8)
def test_forbidden_name_tokens_skip_words_the_source_lines_already_used() -> None:
    names = {  # 코퍼스가 지명 · 서술형 별칭을 캐릭터 표면으로 둔 꼴(장송의 프리렌)
        "6:character:northern-lands": {"northern lands": 6},
        "6:character:eisen": {"eisen": 1, "the warrior of the hero party": 6},
    }
    lines = {1: ["Heiter reveals that she is a war orphan from the Southern Lands."]}
    gate = Gate(stub_work(names=names, lines=lines), 1)
    assert gate.reason("Fern is a war orphan from the Southern Lands.") is None
    assert gate.reason("Fern joins the party.") == "name"  # 원문 줄에 없는 토큰은 그대로 막는다


@pytest.mark.case(8)
def test_forbidden_whole_surfaces_skip_a_surface_the_source_lines_already_used() -> None:
    names = {"6:character:sword-demon": {"sword demon": 30, "the priest": 30}}  # 30화 검귀의 별칭(프리렌)
    lines = {1: ["Heiter the priest asks Frieren to take Fern."]}
    gate = Gate(stub_work(names=names, lines=lines), 1)
    assert gate.reason("Heiter the priest raised Fern.") is None
    assert gate.reason("A sword demon guards the village.") == "name"  # 원문 줄에 없는 표면은 그대로 막는다


def test_forbidden_surfaces_skip_a_word_of_an_alias_the_guide_already_shows() -> None:
    names = {
        "3:character:annie-leonhart": {"annie leonhart": 4},
        "3:character:mr-leonhart": {"mr. leonhart": 34, "leonhart": 38},
        "3:character:dina-fritz": {"dina fritz": 0},  # 노출 정책이 빠진 용어집 행 — 0화로 읽힌다
        "3:character:the-king": {"fritz": 38},
    }
    alias = Event(
        4, 1, "alias", "3:character:annie-leonhart", {"name": "Annie Leonhart"}, "character-graph@1"
    )
    gate = Gate(stub_work(names=names, events=(alias,)), 16)
    assert (
        gate.reason("Annie Leonhart is a cadet.") is None
    )  # 38화의 `leonhart`가 화면에 있는 이름을 막지 않는다
    assert gate.reason("Mr. Leonhart waits for her.") == "name"
    assert gate.reason("Fritz built the walls.") == "name"  # 별칭으로 보여 준 적 없는 말은 그대로 막는다


def test_korean_spelling_of_an_english_alias_is_known_from_the_same_episode() -> None:
    names = {
        "3:character:christa-lenz": {"christa lenz": 3, "historia reiss": 32},  # 델타의 영어 별칭
        "3:character:historia-reiss": {"historia reiss": 38, "히스토리아 레이스": 38},
    }
    pair_korean(names, {"historia reiss": "히스토리아 레이스"})
    work = stub_work(names=names)
    sentence = "히스토리아 레이스는 104기 훈련병입니다."
    assert (Gate(work, 31).reason(sentence), Gate(work, 37).reason(sentence)) == ("name", None)


@pytest.mark.case(2)
def test_exposure_policy_reveal_wins_over_an_earlier_delta_alias_and_the_source_lines() -> None:
    names = {  # 델타가 32화에 별칭을 실었지만 노출 정책표는 스포일러 방지로 38화에 연다(진격의 거인)
        "3:character:christa-lenz": {"christa lenz": 3, "historia reiss": 32},
        "3:character:historia-reiss": {"historia reiss": 38, "히스토리아 레이스": 38},
    }
    alias = Event(32, 1, "alias", "3:character:christa-lenz", {"name": "Historia Reiss"}, "character-graph@1")
    work = stub_work(
        names=names,
        events=(alias,),
        lines={32: ["Christa reveals that her real name is Historia Reiss."]},
        policy={"historia reiss": 38, "히스토리아 레이스": 38},
    )
    sentences = ("Historia Reiss is a cadet.", "히스토리아 레이스는 훈련병입니다.")
    assert [Gate(work, 35).reason(s) for s in sentences] == ["name", "name"]
    assert [Gate(work, 38).reason(s) for s in sentences] == [None, None]
    assert Gate(work, 35).reason("Christa Lenz is a cadet.") is None


@pytest.mark.case(2)
def test_gate_drops_a_surface_only_the_exposure_policy_knows_until_its_reveal() -> None:
    work = stub_work(policy={"gabi braun": 60, "가비 브라운": 60, "ガビ・ブラウン": 60})
    assert [
        Gate(work, 12).reason(s) for s in ("Gabi Braun is a cadet.", "가비 브라운은 전사 후보생입니다.")
    ] == [
        "name",
        "name",
    ]
    assert Gate(work, 60).reason("Gabi Braun is a cadet.") is None
    assert "ガビ・ブラウン" not in {s for s, _, _ in forbidden(work, 12)}  # 일본어 표면은 답에 나오지 않는다


@pytest.mark.case(36)
def test_gate_masks_unrevealed_names_longest_first_but_leaves_names_the_user_wrote() -> None:
    work = stub_work(policy={"historia reiss": 38, "히스토리아 레이스": 38, "reiss": 38})
    text = "Historia Reiss (히스토리아 레이스는) — Reiss family"
    assert Gate(work, 12).mask(text) == "[???] ([???]는) — [???] family"
    assert Gate(work, 12, user_texts=["Historia Reiss가 누구야?"]).mask("Historia Reiss") == "Historia Reiss"
    assert Gate(work, 12).reason("[???]는 훈련병입니다.") == "name"  # 표지를 옮긴 문장은 걷어낸다


def test_gate_filter_returns_only_the_passing_sentences_of_a_whole_text() -> None:
    text = "에렌은 훈련병입니다.\n29화에 본명이 밝혀집니다.\n미카사가 곁에 있습니다."
    assert Gate(stub_work(), 12).filter(text) == "에렌은 훈련병입니다.\n미카사가 곁에 있습니다."
