"""차회 예고 구간 식별 — 본편 끝에 붙는 다음 화 예고를 라인 범위로 갈라낸다.

자막 파일은 본편과 **차회 예고**를 한 파일에 담는다. 예고 대사는 정의상 다음 화 내용이라, 거기서
뽑은 사실이 이 회차 사실로 적재되면 미래 정보가 컷오프를 합법적으로 통과하는 통로가 된다(실측:
3화 자막의 마지막 구간에서 다음 화에 나올 인물의 이름이 3화 사실로 들어왔다).

판별은 두 조건의 곱이다 — **꼬리 구간**에 있고 **예고 표지**를 담은 줄. 표지만 보면 본편 대사 중의
"예고"까지 잡고, 위치만 보면 마지막 대사들이 통째로 잘린다. 표지를 못 찾으면 예고 구간은 없는
것으로 둔다(현행 동작 유지 — 임의 절단 금지).

엔딩 위치를 아는 트랙(`pipeline.subtitle.ending`)에서는 위치 조건을 꼬리 비율 대신 엔딩에 건다 — 꼬리
비율만으로는 본편 마지막 장면의 대사가 표지 낱말을 품을 때 갈리지 않는다.

⚠️ 이 모듈은 원문을 저장하지 않는다. 입력 줄은 전이 값이고 산출은 줄 번호뿐이다.
"""

from __future__ import annotations

import re
import unicodedata
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Sequence

# 예고가 차지하는 꼬리 구간의 폭. 24분 회차의 예고는 30초 안팎이라 줄 수로 한 자릿수 퍼센트지만,
# 예고 앞의 엔딩곡 자막까지 포함되는 편차를 감안해 넉넉히 잡는다. 이 폭 **밖**의 표지는 본편 대사로
# 본다(등장인물이 "예고"를 입에 담는 경우).
PREVIEW_TAIL_RATIO = 0.15

# 예고 표지의 닫힌 집합. 자막 표기가 언어·제작사마다 갈려 한 표기만 두면 못 잡는다.
_PREVIEW_MARKERS: tuple[str, ...] = (
    "次回予告", "次回", "予告",
    "다음화", "다음회", "다음이야기", "차회", "예고",
    "nextepisode", "nexttime", "onthenext", "preview",
)

# 엔딩 기준점이 있을 때 엔딩 시작보다 **앞선** 표지를 예고로 받는 폭 — max(15줄, 전체 줄의 5%). 실측 공식
# 트랙에서 엔딩 앞 표지는 전부 본편 대사였고 모두 엔딩 시작보다 29줄 이상 앞에 있었다. 그래도 폭을 두는 것은
# 예고를 엔딩 앞에 두는 작품이 나와도 놓치지 않기 위해서다 — 변형 시험에서 예고를 엔딩 앞으로 옮기면 이 폭
# 없이는 106개 중 100개를 놓쳤고, 이 폭이면 전부 잡았다.
_NEAR_ENDING_MIN_LINES = 15
_NEAR_ENDING_RATIO = 0.05

_NOISE = re.compile(r"[\s\-‐-―−－·・.,!?！？…:;\"'‘’“”「」『』()（）\[\]{}<>#*~]")


def _key(text: str) -> str:
    """표지 대조용 정규 키 — NFKC + 소문자 + 공백·구두점 제거('다음 화!'와 '다음화'를 같게 본다)."""
    return _NOISE.sub("", unicodedata.normalize("NFKC", text).lower())


def preview_start_line(lines: Sequence[str], *, ending_start: int | None = None) -> int | None:
    """예고 구간의 시작 줄 번호(1-기반). 표지가 없으면 None(예고 구간 없음).

    꼬리 구간에서 **가장 이른** 표지 줄을 시작점으로 삼는다 — 예고는 표지 한 줄로 열리고 파일 끝까지
    이어지므로, 뒤쪽 표지를 잡으면 그 앞의 예고 대사가 본편으로 남는다.

    `ending_start`(엔딩 시작 줄, 1-기반)가 있으면 표지는 엔딩 시작 이후에 있거나, 꼬리 구간 안에서 엔딩
    시작보다 max(15줄, 전체의 5%) 이내로 앞서야 한다. 그런 표지가 없으면 꼬리 구간에 표지가 있어도 예고가
    없다(본편 대사다). 없으면(기준점 없음) 종전 규칙 그대로다.
    """
    total = len(lines)
    if total == 0:
        return None
    tail_start = int(total * (1.0 - PREVIEW_TAIL_RATIO))
    if ending_start is None:
        for index in range(tail_start, total):
            if _is_marker(lines[index]):
                return index + 1  # 1-기반 줄 번호(라인 인용 앵커와 같은 좌표)
        return None
    reach = max(_NEAR_ENDING_MIN_LINES, int(total * _NEAR_ENDING_RATIO))
    for index, line in enumerate(lines):
        number = index + 1
        near = index >= tail_start and 0 < ending_start - number <= reach
        if (number >= ending_start or near) and _is_marker(line):
            return number
    return None


def _is_marker(line: str) -> bool:
    """예고 표지 낱말을 담은 줄인가(정규 키 대조)."""
    key = _key(line)
    return bool(key) and any(marker in key for marker in _PREVIEW_MARKERS)


def anchors_in_preview(anchors: Sequence[int], preview_start: int | None) -> bool:
    """이 사실의 라인 앵커가 예고 구간에 걸치는가 — **하나라도** 걸치면 예고로 본다.

    부분적으로 걸친 사실은 근거의 일부가 이미 다음 화 것이다. 예고로 판정하면 그 사실은 컷오프에서
    다음 화 취급이 되어 이 회차 뷰에서 더 가려지므로, 판정을 넓게 잡는 쪽이 과차단 방향이다.
    """
    if preview_start is None or not anchors:
        return False
    return any(anchor >= preview_start for anchor in anchors)
