"""라운드 0 지적 대장 — 게시될 판에서 무엇이 안 고쳐졌는지 결정적으로 가린다.

하네스 루프가 남기는 판정은 라운드마다 하나씩인데, 검수자가 알아야 하는 것은 라운드별 경위가
아니라 **게시본에 무엇이 남았는가** 하나다. 실측이 그 공백을 보여 줬다: 수리를 돌아 합격한 뷰
13장 전부가 지적 목록이 빈 배열로 남아, 수리가 무엇을 고쳤는지도 무엇을 망쳤는지도 사후에 물을
수 없었다.

여기서 쓰는 판정은 **문자열 대조**다 — 모델도 임계 학습도 타지 않는다. 라운드 0이 지적한 대상
문자열이 게시될 판에 그대로 남아 있으면 안 고쳐진 것이고, 사라졌으면 고쳐진 것이다. 심판이
마지막 라운드에도 같은 자리를 비슷한 문면으로 다시 집었으면 그것도 안 고쳐진 쪽으로 센다 —
수리가 긴 문장에서 낱말 하나만 바꿔 대상 문자열은 사라졌는데 지적 사유는 그대로인 자리를
「고쳤다」로 읽지 않기 위해서다.
"""

from __future__ import annotations

import difflib
import unicodedata
from typing import TYPE_CHECKING, Any

from pipeline.materialize.gates import walk_strings

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.materialize.harness_loop import ViewFinding

# 채택 판정(수리본을 게시할지)이 쓰는 근접도. 공백·문장부호만 흔들린 자리를 잡으려던 값인데, 짧은
# 문장에서는 한 음절 수정도 이 선을 넘는다(「고조 가 몰락…」→「고죠 가 몰락…」이 0.944). 그래서 검수
# 신호를 세는 미해소 판정은 이 값을 쓰지 않는다(`_left_standing`). 채택 축에 남겨 둔 것은 그쪽을
# 바꾸면 게시본 자체가 바뀌기 때문이다 — 이 근접도를 걷어 내는 결정은 신호 판정과 따로 내린다.
_NEAR_IDENTICAL = 0.9

# 심판이 읽는 뷰 렌더는 한 항목 안의 필드를 줄표로, 항목을 줄로 잇는다(`scoring_bridge._section_text`).
# 심판은 그 경계를 걸쳐 인용하기도 한다(「시게모 하루타 — 우타히메에게 몰래 접근해…」). 게시본의
# 문자열 리프는 필드 하나씩이라, 경계를 걸친 인용은 어느 리프에도 통째로 들어 있지 않다.
_RENDER_FIELD_JOINER = " — "

# 마지막 라운드 지적이 **같은 지적의 재진술**인지 볼 근접도. 심판은 같은 결함을 라운드마다 다른
# 문면으로 인용하므로 정확 일치로는 한 번도 못 맞힌다. 실측 분포가 재진술 0.95 대 다른 문장
# 0.06·0.12·0.19로 갈려 그 사이 어디에 두어도 같은 판정이 나온다.
_RESTATED = 0.6


def folded(text: str) -> str:
    """공백을 접은 비교 표현 — 심판은 줄바꿈을 공백으로 바꿔 인용한다."""
    return " ".join(text.split())


def view_leaves(view: Any) -> tuple[str, ...]:
    """뷰의 문자열 리프 전수(공백 접기). 게시될 판을 대조 대상으로 삼는 자리다."""
    seen: list[str] = []

    def _collect(text: str) -> tuple[str, bool]:
        seen.append(folded(text))
        return text, False

    walk_strings(view, _collect)
    return tuple(seen)


def _present_in(target: str, leaves: Sequence[str]) -> bool:
    """대상 문자열이 그 판에 (근접도로) 그대로 있는가 — 채택 판정 전용(`_NEAR_IDENTICAL` 참조)."""
    return any(
        target in leaf or difflib.SequenceMatcher(None, target, leaf).ratio() >= _NEAR_IDENTICAL
        for leaf in leaves
    )


def _skeleton_with_spans(text: str) -> tuple[str, list[int]]:
    """공백·문장부호를 지운 글자열과, 남은 글자마다 원문(NFC) 안 위치."""
    text = unicodedata.normalize("NFC", text)
    kept: list[str] = []
    spans: list[int] = []
    for index, ch in enumerate(text):
        if not ch.isspace() and not unicodedata.category(ch).startswith("P"):
            kept.append(ch)
            spans.append(index)
    return "".join(kept), spans


def _skeleton(text: str) -> str:
    """공백·문장부호를 지운 비교 표현 — 남는 것은 글자뿐이라 한 음절 차이도 그대로 갈린다."""
    return _skeleton_with_spans(text)[0]


def _realizations(skeleton: str, leaves: Sequence[str]) -> set[str]:
    """글자열 `skeleton`이 리프 안에 실제로 쓰인 꼴 전부 — 첫 글자부터 끝 글자까지의 원문 구간.

    같은 글자열이라도 띄어쓰기·문장부호가 다르면 다른 꼴이다(「사이버 사이코」와 「사이버사이코」).
    구간 바깥(앞뒤 공백·마침표)은 꼴에 넣지 않는다 — 심판이 마침표를 빼고 인용해도 같은 꼴로 맞는다.
    """
    out: set[str] = set()
    for leaf in leaves:
        normalized = unicodedata.normalize("NFC", leaf)
        leaf_skeleton, spans = _skeleton_with_spans(normalized)
        start = leaf_skeleton.find(skeleton)
        while start >= 0:
            out.add(normalized[spans[start] : spans[start + len(skeleton) - 1] + 1])
            start = leaf_skeleton.find(skeleton, start + 1)
    return out


def _piece_stands(
    piece: str,
    skeleton: str,
    leaves: Sequence[str],
    original: Sequence[str] | None,
) -> bool:
    """인용 조각 하나가 게시본에 안 고쳐진 채 남았는가(`_left_standing`의 조각 단위 판정)."""
    published = _realizations(skeleton, leaves)
    if original is None:
        return bool(published)
    # 심판이 라운드 0 판을 글자 그대로 인용했으면 그 꼴이 곧 지적받은 자리다. 게시본에 그 꼴이 그대로
    # 있어야 남은 것이다 — 띄어쓰기·문장부호 자체가 결함인 지적(「사이버 사이코」→「사이버사이코」)은
    # 그 꼴이 바뀌면 고쳐진 것이고, 바른 꼴이 뷰의 다른 자리에 있던 것은 상관이 없다.
    own = next(iter(_realizations(skeleton, [folded(piece)])))
    if any(own in leaf for leaf in original):
        return any(own in leaf for leaf in leaves)
    # 인용이 공백·문장부호만 흔들린 경우(심판이 줄바꿈을 공백으로, 낫표를 따옴표로 옮긴 자리)는 라운드 0
    # 판에 실제로 쓰인 꼴을 찾아, 그 꼴이 게시본에 그대로 남았는지 본다.
    written = _realizations(skeleton, original)
    if written:
        return bool(published & written)
    # 글자까지 틀린 인용(심판 오기, 가림 표지를 다른 낱말로 옮긴 인용)은 글자열로는 라운드 0 판에서도 못
    # 찾는다. 종전 근접도로 가리킨 리프를 찾아, 그 리프가 수리에 손대지 않은 채 게시본에 남았으면 남은
    # 것으로 본다 — 수리가 그 리프를 고쳤으면 고쳐진 것이다.
    target = folded(piece)
    pointed = [
        leaf for leaf in original if difflib.SequenceMatcher(None, target, leaf).ratio() >= _NEAR_IDENTICAL
    ]
    if pointed:
        return any(leaf in leaves for leaf in pointed)
    return bool(published)


def _left_standing(target: str, leaves: Sequence[str], original: Sequence[str] | None = None) -> bool:
    """대상 문자열이 게시본에 **안 고쳐진 채** 남았는가 — 검수 신호를 세는 판정.

    근접도로 보면 짧은 대상의 한 음절 수정이 「남았다」로 읽힌다 — 실측(주술 반영 잡): 수리 뒤 합격한
    뷰 중 16장이 「고조 가 몰락에 따른 정치적 파장」→「고죠 가 몰락에 따른 정치적 파장」(0.944)처럼
    실제로 고쳐졌는데 미해소로 세어져 검수 신호가 켜졌다. 그래서 글자 단위로 본다.

    `original`(라운드 0 판의 리프)이 있으면 심판이 가리킨 자리의 **꼴**을 그 판에서 찾아 게시본과 맞댄다.
    공백·문장부호를 지운 글자열만 보면 띄어쓰기를 고친 수리(「사이버 사이코」→「사이버사이코」, 실측
    엣지러너 수리 뒤 합격 뷰)가 「남았다」로 읽혀 가짜 신호가 다시 켜진다. 글자열 비교는 심판의 인용이
    흔들렸을 때 라운드 0 판에서 그 자리를 찾는 데만 쓴다. `original`이 없으면 글자열 포함만 본다.

    심판이 렌더의 필드 경계를 걸쳐 인용했으면 조각마다 따로 대조해, 조각이 **전부** 남아 있을 때만
    남은 것으로 본다. 통째로만 찾으면 그런 인용은 고치지 않아도 늘 「사라졌다」로 읽혀 신호가 조용히
    꺼진다.

    지울 것을 다 지워 글자가 하나도 안 남는 대상(문장부호만 인용)은 원문 그대로 포함 여부를 본다.
    """
    pieces = [
        (piece, skeleton)
        for line in target.splitlines()
        for piece in line.split(_RENDER_FIELD_JOINER)
        if (skeleton := _skeleton(piece))
    ]
    if not pieces:
        flat = folded(target)
        return any(flat in leaf for leaf in leaves)
    return all(_piece_stands(piece, skeleton, leaves, original) for piece, skeleton in pieces)


def repair_regressions(
    final: Sequence[ViewFinding],
    original: Any,
) -> tuple[ViewFinding, ...]:
    """마지막 라운드 지적 중 **수리가 심은** 것 — 대상 문자열이 라운드 0 판에 없던 지적.

    수리를 돌면 심판이 새 지적을 내는 것이 정상이다. 다만 두 갈래가 섞여 있다. 원본에 이미 있던
    문장을 심판이 이번에 집었으면 주의가 옮겨 간 것이라 그 수리본을 채택해도 안전하고, 원본에
    없던 문장이면 수리가 만들어 낸 것이라 채택하면 게시본이 되레 나빠진다.

    실측(live8) 세 건이 정확히 갈렸다 — 추론보드 1화·인물관계도 2화의 새 지적은 원본에 있던
    문장이었고, 시즌요약 3화는 수리가 행위 주체를 「이타도리가 구출」에서 「둘이 함께 구출」로
    바꾸며 만든 문장이었다. 판정은 문자열 존재 여부라 모델도 임계 학습도 타지 않는다.

    대상 문자열이 비면 회귀로 세지 않는다 — 판정할 재료가 없는 지적으로 채택을 막으면, 라운드 0의
    결함이 확실히 남은 원본이 대신 나간다.
    """
    leaves = view_leaves(original)
    return tuple(
        item for item in final if (t := folded(item.target)) and not _present_in(t, leaves)
    )


def standing_findings(
    final: Sequence[ViewFinding],
    published: Any,
    *,
    already: Sequence[ViewFinding] = (),
) -> tuple[ViewFinding, ...]:
    """마지막 라운드 지적 중 **게시본에 그대로 남은** 것(이미 세고 있는 것만 뺀다).

    미해소 대장은 라운드 0 지적만 대조하므로, 수리 뒤 처음 뜬 지적은 게시본에 남아 있어도 사유가
    「남은 지적 없음」이 됐다(실측 live9 인물관계도 3화 — 「스쿠나의 그릇로서」가 게시본에 그대로인데
    사유는 비어 있었다).

    제외 축은 **대장 전체가 아니라 미해소분**이다. 논리 키가 판정기준 × 섹션이라 성기므로, 대장으로
    빼면 「대장 항목은 해소됐는데 같은 섹션에 새 지적이 뜬」 경우가 통째로 묻힌다 — 그 경우가 바로
    이 함수가 잡아야 하는 자리다.
    """
    seen = {item.logical_key for item in already}
    leaves = view_leaves(published)
    # 마지막 라운드는 게시본 자체를 보고 지적했으므로 그 판이 곧 대조 원본이다.
    return tuple(
        item
        for item in final
        if item.logical_key not in seen
        and folded(item.target)
        and _left_standing(item.target, leaves, leaves)
    )


def unresolved_findings(
    baseline: Sequence[ViewFinding],
    published: Any,
    *,
    final: Sequence[ViewFinding] = (),
    original: Any = None,
    near_identical: bool = False,
) -> tuple[ViewFinding, ...]:
    """라운드 0 지적 중 **게시될 판에서 해소되지 않은** 것.

    해소는 두 조건을 모두 만족해야 한다 — 대상 문자열이 게시본에서 사라졌고, 마지막 라운드
    판정에도 같은 자리(판정기준 × 섹션)의 재진술이 없다.

    대상 문자열이 비면 미해소로 센다. 무엇을 봐야 고쳐졌다고 할지 알 수 없는 지적이라, 조용히
    해소로 접으면 검수자가 볼 기회 자체가 사라진다.

    「사라졌다」의 기준은 둘이다. 기본은 검수 신호용 판정(`_left_standing`)이다 — `original`에 라운드 0이
    본 판을 주면 심판이 가리킨 자리의 꼴이 게시본에 그대로 남았는지를 보고, 안 주면 공백·문장부호를
    지운 글자열 포함만 본다. `near_identical`은 수리본 채택 판정이 쓰는 종전 근접도 기준이다 — 채택이
    바뀌면 게시본이 바뀌므로, 신호를 바로잡는 일과 묶지 않고 그 축은 종전 값 그대로 둔다.
    """
    leaves = view_leaves(published)
    original_leaves = view_leaves(original) if original is not None else None
    out: list[ViewFinding] = []
    for item in baseline:
        target = folded(item.target)
        if not target:
            out.append(item)
            continue
        still_present = (
            _present_in(target, leaves)
            if near_identical
            else _left_standing(item.target, leaves, original_leaves)
        )
        restated = any(
            other.logical_key == item.logical_key
            and difflib.SequenceMatcher(None, target, folded(other.target)).ratio() >= _RESTATED
            for other in final
        )
        if still_present or restated:
            out.append(item)
    return tuple(out)
