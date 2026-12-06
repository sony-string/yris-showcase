"""어드민 직접 교정 — 뷰 payload의 지정 자리에 **사람이 쓴 값을 그대로** 얹는다(순수 계층).

## 왜 뷰를 직접 고치는 경로가 필요한가

값 교정의 원래 기전은 근원 사실(delta)을 고치고 뷰를 재투영하는 것이다. 그 경로는 같은 사실이 실린
모든 경계 회차·양 언어 뷰를 한 번에 바로잡는 대신, 뷰가 다시 만들어져야 하므로 번역·심판이 다시
돈다(LLM 호출과 대기). 어드민이 이미 답을 알고 있는 문장 하나를 고치는 데 그 값을 치르지 않겠다는
것이 이 경로의 존재 이유다 — 여기서는 사람이 쓴 문자열이 게시본에 **그대로** 앉는다.

대가는 반경이다. 뷰는 경계 회차별·언어별로 따로 만들어지므로 이 패치는 지목한 뷰 한 장만 고친다.
근원 사실은 그대로라 다른 경계·반대 언어·다음 회차 뷰에는 옛 값이 남는다. 「사실이 틀렸다」는
여전히 델타 교정의 몫이고, 이 경로는 「이 뷰의 이 자리만 손보겠다」의 몫이다.

## 교정본은 대표 자리에 남고, 새 산출은 판으로 쌓인다

교정은 **그 판에서만** 산다 — 이후 재물질화가 사람이 쓴 값을 새 산출 위에 되얹지 않는다. 되얹는
쪽(장부에 남겨 매 산출 위에 재적용)은 반대 함정을 만든다: 근원이 개선돼도 그 자리만 옛 교정이 계속
덮어써서 개선이 영영 보이지 않는다. 대신 명령 없는 재조립이 다른 산출을 내면 그 산출은 새 판으로만
쌓이고 대표 자리는 교정본에 남는다 — 사람 문장이 기계 문장으로 조용히 바뀌면 고친 내용이 사라진 것을
검수자가 알 수 없기 때문이다. 개선은 쌓인 판으로 보이고 대표로 올리는 것은 검수자다. 어드민이 그 뷰에
직접 건 재생성·재번역만 교정을 대체한다. 교정 전/후는 판 축이 들고 있다(`materialized_view.admin_edited`).

경로가 payload에 없으면 **명시 거부**다 — 어드민이 방금 지목한 자리가 없다는 뜻이라 알려 줘야 하고,
조용히 성공으로 닫으면 화면에는 교정이 반영된 것처럼 보인다.

**순수 함수**(DB 무접근) — 입력 payload를 고치지 않고 사본을 낸다.
"""

from __future__ import annotations

import copy
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Mapping


class PatchPathMissing(ValueError):
    """지정 경로가 대상 payload에 없다 — 호출자가 자기 어휘로 감싸 거부한다."""


# 게시본 payload 안에서 **뷰 본문**이 앉는 키. 어드민이 지목하는 좌표(`card_target.view_path`)는
# 이 본문 기준이라(수거가 `core`에서 도는 자리와 같다) 패치도 같은 뿌리에서 걸어야 한다. 루트 기준으로
# 걸면 어드민이 화면에서 고른 카드 경로가 하나도 맞지 않는다.
VIEW_BODY_KEY = "view"


def apply_fields(payload: Mapping[str, Any], fields: Mapping[str, Any], path: str) -> dict[str, Any]:
    """payload 사본의 지정 경로에 **얕은 병합**. 경로가 없으면 `PatchPathMissing`.

    얕은 병합인 이유는 어드민이 화면에서 고치는 단위가 필드이기 때문이다. 값 전체 교체를 쓰면 한
    필드를 고치려고 나머지 필드를 그대로 다시 적어 보내야 하고, 그 재입력이 곧 오기 경로다.

    경로 표기는 점 구분이고 숫자 마디는 배열 인덱스다(`clue.2.description`의 `2`). 사실 payload와
    뷰 payload가 같은 걷기를 쓴다 — 규칙이 두 벌이면 어드민 표면이 낸 경로가 한쪽에서만 맞는다.
    """
    merged = copy.deepcopy(dict(payload))
    if not path:
        merged.update(dict(fields))
        return merged
    node: Any = merged
    for part in path.split("."):
        if isinstance(node, list):
            if not part.isdigit() or int(part) >= len(node):
                raise PatchPathMissing(path)
            node = node[int(part)]
            continue
        if not isinstance(node, dict) or part not in node:
            raise PatchPathMissing(path)
        node = node[part]
    if not isinstance(node, dict):
        raise PatchPathMissing(path)
    node.update(dict(fields))
    return merged


def patch_payload(
    payload: Mapping[str, Any], view_path: str, fields: Mapping[str, Any]
) -> dict[str, Any]:
    """게시본 payload의 **뷰 본문** 기준으로 한 자리를 덮는다 → 패치된 payload.

    본문이 없거나 매핑이 아니면 경로 부재로 본다 — 미게시로 비운 행(번역 실패·계약 결손)에 교정을
    심으면 비어 있어야 할 행이 어드민 문장 한 줄짜리 게시본이 된다.
    """
    body = payload.get(VIEW_BODY_KEY)
    if not isinstance(body, dict):
        raise PatchPathMissing(view_path)
    return {**dict(payload), VIEW_BODY_KEY: apply_fields(body, fields, view_path)}
