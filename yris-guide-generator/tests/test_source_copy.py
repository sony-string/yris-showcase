"""사실 서술의 대사 옮김 검사(source_copy.py) — 원문 비저장의 서술 열 방어.

대상: `pipeline.subtitle.source_copy`. 모델 사실의 서술(content)은 영속되므로 거기 자막 대사가 글자째 실리면
원문 비저장이 서술 열로 깨진다. 판정은 대조 키로 연속해서 겹치는 구간 — 히라가나 2글자 이상 든 10글자 이상,
또는 문자 무관 20글자 이상. 서술에 적은 일본어 이름(가타카나·한자)은 걸리지 않아야 한다. 합성 줄만 쓴다.
"""

from __future__ import annotations

from pipeline.subtitle.source_copy import SourceCopyGuard

_LINES = (
    "リヴァイ・アッカーマンが来た",
    "壁の外には何があるんだろう",
)


def test_source_copy_lets_a_japanese_full_name_in_the_content_through() -> None:
    # 가타카나 이름은 키로 10글자지만 히라가나가 없다 — 이름은 원문 비저장이 막는 대상이 아니다.
    guard = SourceCopyGuard(_LINES)
    assert guard.copies("リヴァイ・アッカーマン이 등장한다") is False
    # 이름 뒤 조사 하나(히라가나 1글자)가 딸려 와도 이름이다.
    assert guard.copies("リヴァイ・アッカーマンが 도착한다") is False


def test_source_copy_catches_any_overlap_of_twenty_characters_without_hiragana() -> None:
    kanji = "超大型巨人出現壁内人類活動領域縮小決定事項"  # 한자 21글자 — 히라가나 없음
    guard = SourceCopyGuard([kanji])
    assert guard.copies(f"방송이 「{kanji}」을 알린다") is True
    assert guard.copies(f"방송이 「{kanji[:19]}」을 알린다") is False  # 19글자
    korean = "오늘부터 우리는 조사병단의 일원으로서 벽 밖으로 나간다"
    assert SourceCopyGuard([korean]).copies(f"단장이 「{korean}」고 선언한다") is True


def test_source_copy_catches_dialogue_copied_across_two_lines() -> None:
    # 줄마다의 겹침은 6·9글자라 한 줄씩 보면 놓친다 — 대사를 이어서 본다.
    guard = SourceCopyGuard(["俺は今日から", "調査兵団に入るんだ"])
    assert guard.copies("「俺は今日から調査兵団に入るんだ」라고 말한다") is True


def test_source_copy_catches_kana_only_dialogue_copied_inside_round_brackets() -> None:
    # 대조 키의 괄호 읽기 제거가 서술 쪽에서는 가나만으로 된 대사를 괄호째 지운다 — 지우지 않은 키로도 본다.
    guard = SourceCopyGuard(["ありがとうございました", "（虎杖悠仁(いたどりゆうじ)）俺は虎杖悠仁だ"])
    assert guard.copies("고맙다고 인사한다(ありがとうございました)") is True
    # 서술에 적은 이름 읽기는 대사의 이름 뒤 글자와 이어지지 않는다.
    assert guard.copies("이타도리 유지(虎杖悠仁(いたどりゆうじ))가 자기소개한다") is False


def test_source_copy_does_not_join_a_speaker_label_with_its_dialogue() -> None:
    # 표기 이름과 대사 첫 몇 글자를 이으면 이름을 적은 서술이 대사를 옮긴 것처럼 보인다.
    guard = SourceCopyGuard(["（ミカサ・アッカーマン）えっと", "風が強い"])
    assert guard.copies("ミカサ・アッカーマンえっと") is False

