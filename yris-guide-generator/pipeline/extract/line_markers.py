"""본문 속 줄 번호 표기 걷어내기 — 「(line 7)」 같은 인용 꼬리를 payload 문자열에서 지운다.

추출 프롬프트는 근거 줄 번호를 reasoning과 인용 칸(`citations`)에 적게 하는데, 모델이 같은 번호를
사실 본문에도 괄호로 붙여 낸다. 한 줄이 한 문장인 자막 줄거리 입력에서 특히 잦다(실측 — 황천의
츠가이 2·3화 전투 기록 `cause`·추론 보드 `detail`에 「(line 7)」·「(lines 14, 15)」가 실렸고, 한국어
번역이 그것을 「(7행)」으로 옮겼다). 줄 번호는 사용자가 볼 수 없는 입력 좌표라 화면에서는 뜻이 없다.

지우는 것은 **괄호 안이 줄 번호 참조뿐인 덩어리**다 — 「(line 7)」·「(Lines 14-15)」·「(lines 3 and 5)」·
「(line 7; line 9)」·「[line 7]」. 괄호 안에 다른 낱말이 섞이면(「(line of sight)」·「(the front line)」·
「(line 3 of the poem)」) 건드리지 않고, 괄호 밖의 「Line 3 of the poem」도 그대로 둔다. 「(L7)」 같은
약식은 산출에서 본 적이 없어 넣지 않았다 — 지우는 함수라 넓게 잡으면 본문이 깎인다.

인용 칸(`RawCitation`)은 이 함수의 대상이 아니다. 그라운딩이 보는 근거는 그쪽이고, 여기서 지우는
것은 본문에 새어 나온 사본이다.

**걷어낼 것이 없는 값은 같은 객체를 그대로 돌려준다.** 물질화 읽기 표면도 이 함수를 거치는데, 깨끗한
payload가 한 글자라도 달라지면 그 뷰의 입력 해시가 움직여 재조립(번역·심판 콜)이 일어난다.
"""

from __future__ import annotations

import re
from collections.abc import Mapping
from typing import Any

# 번호 하나 또는 범위(하이픈·대시류·to). 대시는 모델이 쓰는 꼴을 다 받는다(-·‐·‑·‒·–·—·−).
_RANGE = r"\d+(?:\s*(?:[-‐‑‒–—−]|to)\s*\d+)?"
# 참조 사이 이음 — 쉼표·세미콜론·앰퍼샌드(뒤에 and가 붙어도 된다)·and.
_SEP = r"(?:\s*[,;&]\s*(?:and\s+)?|\s+and\s+)"
# 괄호 안 전체 — 첫 참조는 line/lines로 시작하고, 이어지는 참조는 그 낱말을 되풀이해도 생략해도 된다.
_BODY = rf"\s*lines?\s*{_RANGE}(?:{_SEP}(?:lines?\s*)?{_RANGE})*\s*"
_MARKER_CORE = rf"(?:\({_BODY}\)|\[{_BODY}\])"
# 줄 머리의 표기는 뒤 공백을, 그 밖의 표기는 앞 공백을 함께 지운다 — 「villagers (line 7), and」 →
# 「villagers, and」, 「(line 7) Asa」 → 「Asa」. 줄 바꿈은 건드리지 않는다(문단 경계 보존).
_MARKER = re.compile(
    rf"^[^\S\n]*{_MARKER_CORE}[^\S\n]*|[^\S\n]*{_MARKER_CORE}",
    re.IGNORECASE | re.MULTILINE,
)


def _drop(match: re.Match[str]) -> str:
    """표기 자리를 비운다 — 양옆이 글자로 맞닿게 되면 공백 하나를 남긴다(낱말끼리 붙지 않게)."""
    text = match.string
    before = text[match.start() - 1] if match.start() > 0 else ""
    after = text[match.end()] if match.end() < len(text) else ""
    return " " if before.isalnum() and after.isalnum() else ""


def strip_line_markers(value: Any) -> Any:
    """문자열 리프의 줄 번호 표기를 지운다 — 매핑·시퀀스는 원소별 재귀(키는 계약 어휘라 그대로).

    바뀐 것이 없으면 입력 객체를 그대로 돌려준다(위 모듈 설명 — 깨끗한 payload의 해시 불변).
    """
    if isinstance(value, str):
        if _MARKER.search(value) is None:
            return value
        return _MARKER.sub(_drop, value)
    if isinstance(value, Mapping):
        cleaned = {key: strip_line_markers(item) for key, item in value.items()}
        changed = any(cleaned[key] is not item for key, item in value.items())
        return cleaned if changed else value
    if isinstance(value, (list, tuple)):
        items = [strip_line_markers(item) for item in value]
        if all(new is old for new, old in zip(items, value, strict=True)):
            return value
        return tuple(items) if isinstance(value, tuple) else items
    return value
