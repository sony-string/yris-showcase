"""회차 등장 인물 근거 — 자막 화자 표기·이름 언급을 캐릭터 참조에 결정적으로 잇는다(LLM 0).

실측(진격거 37화 CC): 화자 표기 82줄·24종, 전체 이름 스캔은 4명·첫 이름까지 넓히면 14명.
잘못 잇는 것이 못 잇는 것보다 나쁘다(무관 인물의 능력이 그 회차 표에 오른다) — 공유 토큰은 잇지 않는다.
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.subtitle.name_scan import scan_speaker_tags
from pipeline.subtitle.presence import (
    EVIDENCE_MENTION,
    EVIDENCE_SPEAKER,
    resolve_presence,
    surface_index,
)
from pipeline.subtitle.records import EpisodePresence
from pipeline.subtitle.store_memory import InMemorySubtitleStore


@dataclass(frozen=True)
class _Name:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()


NAMES = [
    _Name("c:eren", "Eren Yeager", "エレン・イェーガー"),
    _Name("c:mikasa", "Mikasa Ackerman", "ミカサ・アッカーマン"),
    _Name("c:levi", "Levi Ackerman", "リヴァイ・アッカーマン"),
    _Name("c:annie", "Annie Leonhart", "アニ・レオンハート"),
    _Name("c:grisha", "Dr. Grisha Yeager", None),
]


def test_surface_index_links_full_names_and_unique_first_names_only() -> None:
    index = surface_index(NAMES)
    assert index["Eren Yeager"] == "c:eren"
    assert index["エレン・イェーガー"] == "c:eren"
    assert index["エレン"] == "c:eren"
    assert index["Eren"] == "c:eren"
    assert index["Grisha"] == "c:grisha"
    # 두 인물이 공유하는 성은 잇지 않는다(미카사·리바이 아커만) — 잘못 잇는 것이 못 잇는 것보다 나쁘다.
    assert "Ackerman" not in index and "アッカーマン" not in index
    # 공유 성(Yeager)은 빠져도 각자의 첫 이름은 남는다.
    assert "Yeager" not in index
    # 호칭·2음절 CJK 토큰은 이름이 아니다(스캔과 같은 규칙 — 「アニ」는 무관한 낱말 안에서 걸린다).
    assert "Dr" not in index and "アニ" not in index
    assert index["Annie"] == "c:annie"


def test_resolve_presence_keeps_speakers_with_and_without_a_link_and_linked_mentions() -> None:
    lines = ["（エレン）行くぞ", "（兵士）はっ！", "ミカサ 待て", "（ミカサ）はい", "アッカーマン家の"]
    rows = resolve_presence(3, 37, "cc", lines, NAMES)
    speakers = {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_SPEAKER}
    assert speakers == {("エレン", "c:eren"), ("兵士", ""), ("ミカサ", "c:mikasa")}
    mentions = {(r.surface, r.entity_ref, r.line) for r in rows if r.evidence == EVIDENCE_MENTION}
    assert mentions == {("ミカサ", "c:mikasa", 3)}  # 공유 성 「アッカーマン」은 언급으로도 잇지 않는다
    assert all(r.anime_id == 3 and r.episode_ordinal == 37 and r.track == "cc" for r in rows)


def test_memory_store_replaces_presence_per_episode_and_track() -> None:
    store = InMemorySubtitleStore()
    row = EpisodePresence(3, 1, "cc", "エレン", EVIDENCE_SPEAKER, "c:eren", 2)
    store.put_presence(3, 1, "cc", [row])
    store.put_presence(3, 2, "cc", [EpisodePresence(3, 2, "cc", "ミカサ", EVIDENCE_SPEAKER, "c:mikasa", 5)])
    assert [r.entity_ref for r in store.presence_for(3)] == ["c:eren", "c:mikasa"]
    store.put_presence(3, 1, "cc", [])  # 재파생 = 통째 교체
    assert [r.entity_ref for r in store.presence_for(3)] == ["c:mikasa"]
    assert store.presence_for(4) == []


def test_a_shared_first_name_links_to_the_sole_main_character_only() -> None:
    """같은 첫 이름을 나눠 가지면 원칙은 미연결 — 주연이 정확히 하나일 때만 주연에게 잇는다.

    실측: 「エレン」을 주인공 에렌과 조연 에렌 크루거가 나눠 가져 원칙대로면 주인공이 35~37화 표에서
    사라졌다. 조연끼리 나눠 가진 「伏黒」는 여전히 잇지 않는다.
    """
    roster = [
        _Name("c:eren", "Eren Yeager", "エレン・イェーガー", role="MAIN", alt_names=("Eren Jaeger",)),
        _Name("c:kruger", "Eren Kruger", "エレン・クルーガー"),
        _Name("c:megumi", "Megumi Fushiguro", "伏黒恵"),
        _Name("c:toji", "Toji Fushiguro", "伏黒甚爾"),
    ]
    index = surface_index(roster)
    assert index["エレン"] == "c:eren" and index["Eren"] == "c:eren"
    assert index["Eren Jaeger"] == "c:eren"  # 출연 목록의 별칭 표기도 이어진다
    rows = resolve_presence(1, 1, "cc", ["（エレン）行く", "（伏黒）待て", "（クルーガー）…"], roster)
    assert {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_SPEAKER} == {
        ("エレン", "c:eren"),
        ("伏黒", ""),
        ("クルーガー", "c:kruger"),
    }


def test_mentions_do_not_use_the_main_tiebreak_for_shared_surnames() -> None:
    """성만 부른 언급은 가문을 가리킨다 — 주연에게 붙이지 않는다(실측 페이트 제로 「Einzbern」→이리스필).

    화자 표기는 말하는 사람이 하나라 주연 규칙이 그대로다.
    """
    roster = [
        _Name("c:iri", "Irisviel von Einzbern", "アイリスフィール・フォン・アインツベルン", role="MAIN"),
        _Name(
            "c:illya",
            "Illyasviel von Einzbern",
            "イリヤスフィール・フォン・アインツベルン",
            alt_names=("Illya",),
        ),
    ]
    rows = resolve_presence(1, 1, "plain", ["（Einzbern）…", "the Einzbern family", "Illya!"], roster)
    assert {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_SPEAKER} == {
        ("Einzbern", "c:iri")
    }
    assert {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_MENTION} == {
        ("Illya", "c:illya")
    }
    assert "Einzbern" not in surface_index(roster, main_tiebreak=False)


def test_one_letter_aliases_and_latin_fragments_are_not_indexed() -> None:
    """한 글자 별칭·원어 표기 안의 라틴 조각(「L」)은 대사의 같은 글자마다 걸린다(실측 데스노트)."""
    roster = [
        _Name("c:l", "L Lawliet", "エル・ローライト", role="MAIN"),
        _Name("c:lind", "Lind L. Tailor", "リンド・L・テイラー", alt_names=("L",)),
    ]
    index = surface_index(roster)
    assert "L" not in index
    assert index["Lawliet"] == "c:l" and index["Tailor"] == "c:lind"


def test_a_hiragana_given_name_speaker_links_by_name_suffix_only() -> None:
    """히라가나 이름 조각은 성명의 뒤(이름 자리)와 같을 때만 잇는다(실측 슈타인즈 게이트 「まゆり」)."""
    roster = [
        _Name("c:mayuri", "Mayuri Shiina", "椎名まゆり"),
        _Name("c:okabe", "Rintarou Okabe", "岡部倫太郎"),
    ]
    lines = ["（まゆり）トゥットゥルー", "（岡部）ふむ", "（おかべ）…", "（みんな）おー"]
    rows = resolve_presence(1, 1, "plain", lines, roster)
    assert {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_SPEAKER} == {
        ("まゆり", "c:mayuri"),
        ("岡部", "c:okabe"),
        ("おかべ", ""),
        ("みんな", ""),
    }


def test_katakana_only_names_do_not_accept_partial_fragments() -> None:
    """가타카나만으로 적힌 이름은 조각으로 잇지 않는다 — 「ネス」는 「ハンネス」가 아니다.

    실측 진격거 16~18화: 조사병 네스가 한네스에게 붙었다.
    한자 성명은 종전대로 앞·뒤 조각을 잇는다(「五条」→五条悟).
    """
    roster = [
        _Name("c:hannes", "Hannes", "ハンネス"),
        _Name("c:gojo", "Satoru Gojo", "五条悟"),
    ]
    rows = resolve_presence(1, 16, "cc", ["（ネス）行け", "（ハンネス）おう", "（五条）よし"], roster)
    assert {(r.surface, r.entity_ref) for r in rows if r.evidence == EVIDENCE_SPEAKER} == {
        ("ネス", ""),
        ("ハンネス", "c:hannes"),
        ("五条", "c:gojo"),
    }


def test_furigana_and_ass_residue_labels_are_read_as_speakers() -> None:
    """후리가나 소개 표기와 위치 지정 잔재 뒤의 표기도 화자 표기다 — 이름 부분으로 잇고, 언급으로 세지 않는다.

    종전엔 둘 다 표기로 못 읽어 표기 문자열이 대사로 남았고, 언급 스캔이 그 표기를 대사 언급으로 셌다.
    """
    roster = [_Name("c:hanako", "Hanako Sakurai", "桜井花子"), _Name("c:zex", "Zex", "ゼクス")]
    lines = ["（桜井花子(さくらいはなこ)）はじめまして", "{\\an8}（ゼクス）来たか"]
    rows = resolve_presence(1, 1, "cc", lines, roster)
    assert {(r.surface, r.entity_ref, r.evidence) for r in rows} == {
        ("桜井花子", "c:hanako", EVIDENCE_SPEAKER),
        ("ゼクス", "c:zex", EVIDENCE_SPEAKER),
    }


def test_reading_colon_and_broken_labels_are_read_as_speakers_not_mentions() -> None:
    """읽기가 여러 군데 낀 표기·콜론형·두 줄로 끊긴 표기도 화자 표기다 — 안의 이름을 언급으로 세지 않는다."""
    roster = [
        _Name("c:hanako", "Hanako Sakurai", "桜井ハナコ"),
        _Name("c:zex", "Zex", "ゼクス"),
        _Name("c:taro", "Taro Kawanami", "カワナミ・タロウ"),
    ]
    lines = ["（桜井(さくらい)ハナコ）はじめまして", "((ｾﾞｸｽ:来たか", "（カワナミ･", "タロウ）行くぞ"]
    rows = resolve_presence(1, 1, "cc", lines, roster)
    # 끊긴 표기는 합성 표기처럼 구분자로 나눠 잇는다 — 두 조각이 한 인물로 이어져 한 행만 남는다.
    assert {(r.entity_ref, r.evidence, r.line) for r in rows} == {
        ("c:hanako", EVIDENCE_SPEAKER, 1),
        ("c:zex", EVIDENCE_SPEAKER, 2),
        ("c:taro", EVIDENCE_SPEAKER, 3),
    }
