"""사실 서술이 자막 대사를 글자째 옮겼는가 — 모델 사실 적재 전의 결정적 검사(원문 비저장).

모델 사실의 서술(content)은 `subtitle_fact.content`로 영속되고 정합·보강·채점의 근거로 흘러간다. 자막 원문은
비저장인데, 서술에 대사가 글자째 실리면 그 규율이 서술 열을 통해 깨진다. 지시문은 서술을 한국어로 쓰라고
하지만 모델은 대사를 「」로 그대로 옮겨 붙이거나 일본어로 요약하기도 한다 — 지시문만으로는 막히지 않으므로
적재 전에 거른다. 걸린 사실은 고치지 않고 떨어뜨린다: 옮긴 구간만 잘라 내면 뜻이 바뀐 서술이 남는다.

판정은 서술과 자막 대사가 대조 키(`pipeline.subtitle.citations.match_key` — 폭·공백·문장부호·자막 태그·괄호
읽기를 흡수한다)로 **연속해서 겹치는 구간**이다.
  - 10글자 이상이고 그 안에 히라가나가 2글자 이상이면 옮긴 것이다.
  - 문자와 무관하게 20글자 이상이면 옮긴 것이다.
히라가나 조건을 두는 이유: 서술은 일본어 이름을 표기 그대로 적을 수 있다(「リヴァイ・アッカーマン」은 키로
가타카나 10글자다). 이름은 원문 비저장이 막는 대상이 아니고, 대사를 옮기면 조사·어미의 히라가나가 딸려 온다.
20글자 조건은 히라가나 없이 긴 구간(한자·가타카나만의 대사, 한국어 자막 트랙)을 받는다.

서술은 괄호 읽기를 지우지 않은 키로도 한 번 더 본다. 대조 키는 자막의 후리가나(「呪術(じゅじゅつ)」)를
흡수하려 가나만 든 둥근 괄호를 통째로 지우는데, 서술에서는 같은 규칙이 가나만으로 된 대사를 괄호에 넣어 옮긴
것(「고맙다고 한다(ありがとうございました)」)까지 지워 옮김이 키에서 사라진다. 대사 쪽은 읽기를 지운 키
그대로라 서술에 적은 이름 읽기(「虎杖悠仁(いたどりゆうじ)」)는 대사의 이름 뒤 글자와 이어지지 않는다.

대사는 화자 표기를 뗀 줄들을 **이어서** 본다 — 두 줄에 걸친 대사를 옮기면 줄마다의 겹침은 짧아 한 줄씩
보면 놓친다. 표기는 이어 붙이지 않는다: 표기는 이름이라 서술에 그대로 적혀도 되는데, 이어 붙이면 표기 이름과
대사 첫 몇 글자가 한 구간이 되어 이름을 적은 서술이 대사를 옮긴 것처럼 보인다.

⚠️ 이 모듈은 아무것도 저장하지 않는다. 자막 줄은 전이 값이고 산출은 참·거짓 하나다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from pipeline.subtitle.citations import match_key
from pipeline.subtitle.name_scan import strip_speaker_tags

if TYPE_CHECKING:
    from collections.abc import Sequence

# 히라가나가 들어 있으면 옮긴 것으로 보는 겹침 길이와 그 안의 히라가나 최소 수.
_KANA_RUN = 10
_KANA_RUN_MIN_HIRAGANA = 2
# 문자와 무관하게 옮긴 것으로 보는 겹침 길이.
_ANY_RUN = 20


class SourceCopyGuard:
    """한 회차 자막 대사에 대한 옮김 검사기 — 대사 키와 그 10글자 조각 색인을 한 번만 만든다.

    한 회차의 모델 사실 수십 건을 같은 대사에 대어 보므로, 사실마다 대사 전체를 훑지 않고 조각 색인에서
    겹침 후보 자리만 찾아 늘려 본다. 겹침이 10글자 이상이면 그 첫 10글자가 반드시 색인에 있으므로 빠뜨리는
    구간이 없다.
    """

    def __init__(self, lines: Sequence[str]) -> None:
        self._stream = "".join(match_key(spoken) for spoken in strip_speaker_tags(lines))
        self._grams: dict[str, list[int]] = {}
        for at in range(len(self._stream) - _KANA_RUN + 1):
            self._grams.setdefault(self._stream[at : at + _KANA_RUN], []).append(at)

    def copies(self, content: str) -> bool:
        """서술이 대사를 옮겼는가 — 서술의 두 키(읽기를 지운 것·지우지 않은 것) 가운데 하나라도 겹침 구간이
        판정 조건을 채우면 참."""
        keys = dict.fromkeys((match_key(content), match_key(content, drop_readings=False)))
        return any(self._overlaps(text) for text in keys)

    def _overlaps(self, text: str) -> bool:
        for start in range(len(text) - _KANA_RUN + 1):
            for at in self._grams.get(text[start : start + _KANA_RUN], ()):
                length = _common_run(text, start, self._stream, at)
                if length >= _ANY_RUN or _hiragana(text[start : start + length]) >= _KANA_RUN_MIN_HIRAGANA:
                    return True
        return False


def _common_run(text: str, start: int, stream: str, at: int) -> int:
    """`text[start:]`과 `stream[at:]`이 앞에서부터 같은 글자 수."""
    length = 0
    while (
        start + length < len(text)
        and at + length < len(stream)
        and text[start + length] == stream[at + length]
    ):
        length += 1
    return length


def _hiragana(text: str) -> int:
    return sum(1 for ch in text if "ぁ" <= ch <= "ゖ")
