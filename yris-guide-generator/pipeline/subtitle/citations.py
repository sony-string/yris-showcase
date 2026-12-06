"""라인 인용 결정적 검증(CoT 계약 · 의미 검증 준용).

라인 인용 = 그라운딩(모델 사전지식 근거 금지) 감사 근거. reasoning이 인용한 줄 번호가 **입력에 실재**하고 그
줄 내용과 부합하는지 **결정적 후처리**로 검증한다 — 부재·불일치 = 모델 사전지식 의심. 이 검증은 규칙(하·
결정적) 층이다(LLM으로 하면 계약 위반 — PRD 배치).

⚠️ 줄 번호가 원문 비저장 체제의 영속 앵커다 — 저장 레코드엔 줄 번호(+판정)만 남기고 원문·quote는 담지 않는다.
같은 규율이 관측 축에도 걸린다: 이 모듈이 만든 번호 렌더가 프롬프트로 나갈 때 `numbered_redaction`이
그 블록을 관측 사본에서 가리라고 표시한다(발신 프롬프트는 불변 — 표시는 사본에만 작용한다).
판정 권위는 최종 출력(결정적 게이트가 권위) — reasoning은 그라운딩 감사용이지 게이트 입력이 아니다.

이 모듈의 소비자는 파생(derive)이다 — 모델은 인용마다 그 줄의 자막 원문을 **글자 그대로** 옮긴 `quote`를
내고, 검증은 그 원문을 인용 줄과 글자로 대조한다(`verify_citations`). 사실 서술(content)은 한국어라 대조
대상이 아니다: 종전에는 인용에 붙은 짧은 주장 문장을 줄과 대조했는데, 모델이 그 문장을 서술 언어(한국어)로
번역해 내서 일본어 줄과 글자가 겹칠 수 없었다 — 실측 8콜에서 모델 사실 315건이 전량 탈락했고, 줄 번호는
정확했으며 표본 72건 중 날조는 0건이었다. 그래서 대조 재료를 「원문 그대로 옮긴 것」으로 바꿨다. 두 언어를
오가는 대조(번역 경유)는 비결정성이 판정에 섞여 들어오므로 쓰지 않는다.

대조는 인용 줄의 **대사 부분**(줄 머리 화자 표기를 뗀 것 — `pipeline.subtitle.name_scan.dialogue_line`)과
한다. 표기는 제작자가 붙인 이름이라 대사가 아니고, 표기만 옮긴 인용이 「그 줄을 읽었다」로 통과하면 표기에만
있는 이름을 근거로 든 사실이 그대로 들어온다. 한 문장이 여러 줄에 걸치면 **인용한 줄끼리만** 이어 대조한다
— 인용하지 않은 이웃 줄을 끌어오면 모델이 보여 주지 않은 근거로 통과시키는 셈이고, 떨어진 두 줄을 이으면
줄 경계에서 없는 문장이 만들어진다. 그래서 잇는 것은 연달아 인용한 줄뿐이고, 그 묶음도 한 구간(본편·차회
예고·잘라낸 엔딩 뒤) 안에서만 잇는다: 예고 시작이나 엔딩 절단을 가로지르면 본편 대사와 다음 화 대사가 한
문장으로 붙어, 예고 근거가 본편 근거로 읽힌다.

**대사 없는 줄**(화자 표기만 있는 줄·「（刺す音）」 같은 소리 묘사뿐인 줄)을 가리킨 인용은 판정에서
뺀다 — 실패로도 통과로도 세지 않는다. 그런 줄은 대조할 대사가 없어 원문을 아무리 옮겨도 맞을 수 없고, 다른
인용이 다 맞은 사실이 그 한 건 때문에 떨어졌다(실측 4개 회차: 탈락 19건 중 8건). 다만 빼는 것은 원문이 그
줄과 연달아 인용한 줄들(같은 구간)의 글자 — 표기·소리 묘사·대사 — 로만 되어 있을 때다. 그 밖의 글자가 든
원문은 입력에 없는 원문이라 대사 줄 인용처럼 실패로 센다: 빼 주면 지어낸 원문을 대사 없는 줄 번호에 붙인
사실이 맞는 인용 하나만 더 달고 통과한다(사전지식 신호를 놓치는 방향이다). 사실이 서려면 판정에 남은 인용이
하나 이상이고 전부 맞아야 한다 — 대사 없는 줄만 인용해 남은 인용이 없는 사실은 `non_dialogue_only`로
떨어진다. 빠진 인용의 줄은 앵커에 남지만(예고 판정은 그 줄까지 본다), 원문이 대사와
맞은 줄(`spoken_anchors`)에는 들지 않는다: 이름 공개 표기는 맞은 대사 줄에서만 찾으므로 화자 표기만 옮긴
인용은 이름 공개의 근거가 되지 못한다. 소리 묘사는 대사 부분에 남은 괄호 가운데 표기 꼴(이름이나 명사로
끝나는 묘사 — `pipeline.subtitle.name_scan.label_shaped`)인 것이다. 문장 꼴 괄호(혼잣말)는 대사로 남는다.

보강(enrich)은 자막 원문이 아니라 파생 사실 목록을 입력으로 받아 닫힌 목록 번호 대조로 검증한다
(`pipeline.subtitle.fact_refs`). 문자 계열 판별·토큰 겹침 대조는 그 모듈이 쓴다(`content_matches`·
`same_script`).
"""

from __future__ import annotations

import re
import unicodedata
from bisect import bisect_right
from dataclasses import dataclass
from typing import TYPE_CHECKING

from llm.observation import ObservedRedaction

from pipeline.subtitle.enums import FactDropReason
from pipeline.subtitle.name_scan import dialogue_line, label_shaped, strip_speaker_tag
from pipeline.subtitle.records import CitationVerdict

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.subtitle.records import Citation

# claim 토큰이 인용 줄에 얼마나 겹쳐야 "부합"으로 볼지(과소검출 = 누출 방향이라 보수적으로 낮지 않게).
_MATCH_THRESHOLD = 0.5
_TOKEN_MIN_LEN = 2  # 조사·기호 잡음 배제
# 인용 원문의 최소 글자 수(대조 키 기준). 한 글자 인용은 아무 줄에나 들어 있어 그 줄을 읽었다는 증거가 못
# 된다. 줄 대사 자체가 이보다 짧으면 줄 전체를 옮겨야 한다.
_QUOTE_MIN_CHARS = 2
# 대조 전에 지우는 자막 태그 — ASS 덮어쓰기(「{\an8}」)·HTML 꼴 서식(「<i>」). 원문에 남아 있어도 모델이
# 옮기지 않는 일이 잦고, 양쪽에서 같이 지우므로 대조가 느슨해질 뿐 없는 글자가 생기지 않는다.
_SUBTITLE_TAGS = re.compile(r"\{[^}]*\}|<[^>]*>")
# 괄호 읽기(「呪術(じゅじゅつ)」) — 가나·공백·가운뎃점만 든 괄호. 모델은 읽기를 빼고 옮기는 일이 잦다.
# 양쪽에서 같이 지우므로 없는 글자가 생기지 않는다.
_READING = re.compile(r"[（(][ぁ-ゟ゠-ヿー\s　・]{1,30}[）)]")
# 대사 부분에 남은 괄호(전각·반각 둥근 괄호와 대괄호) — 안이 표기 꼴이면 소리 묘사로 지운다.
_PAREN_SEGMENT = re.compile(r"[（(［\[]([^（）()［］\[\]\n]{1,24})[）)］\]]")
# 화자 표기 머리에서 대조에 쓰지 않는 앞부분 — 한 큐 두 화자 줄의 대시와 공백.
_HEAD_LEAD = "-‐―－– 　"
# 줄 하나가 실패할 때 사실 단위 사유로 고르는 순서 — 앞쪽일수록 사전지식 신호가 강하다(없는 줄 번호 >
# 원문 없음 > 구간을 가로지른 이어 붙이기 > 인용 안 한 이웃 줄까지 걸친 원문 > 원문 불일치).
_REASON_ORDER: tuple[str, ...] = (
    FactDropReason.LINE_MISSING.value,
    FactDropReason.QUOTE_MISSING.value,
    FactDropReason.SEGMENT_CROSS.value,
    FactDropReason.UNCITED_NEIGHBOUR.value,
    FactDropReason.QUOTE_MISMATCH.value,
)
# 탈락 사유를 가를 때만 보는 이웃 폭 — 인용 줄 앞뒤 이 줄 수 안의 인용 안 한 줄까지 이어 보면 맞는지. 판정은
# 바뀌지 않는다(그 인용은 떨어진다). 지시문 위반(걸친 줄을 다 인용하지 않음)과 번역·의역을 기록에서 가른다.
_NEIGHBOUR_REACH = 2


@dataclass(frozen=True)
class CitationCheck:
    """인용 집합 검증 결과. `all_grounded`가 그라운딩 게이트(수용 조건 ①·derive 격리 판정)."""

    verdicts: tuple[CitationVerdict, ...]
    all_present: bool  # 모든 인용 줄이 입력에 존재
    all_grounded: bool  # 판정에 남은 인용(빠진 대사 없는 줄 인용 제외)이 하나 이상이고 모두 present·부합
    line_anchors: tuple[int, ...]  # present인 줄 번호(저장 앵커 — 원문 비저장 무저촉 · 대사 없는 줄 포함)
    # 그라운딩 실패 시 그 사실의 탈락 사유(`FactDropReason` 값 — 통과면 빈 값). 인용이 여럿 실패하면 사전지식
    # 신호가 가장 강한 것 하나다.
    drop_reason: str = ""
    # 원문이 대사와 맞은 줄 번호 — 이름 공개 표기는 이 줄의 대사에서만 찾는다(대사 없는 줄은 들지 않는다).
    spoken_anchors: tuple[int, ...] = ()


def numbered_prompt(lines: Sequence[str]) -> str:
    """입력 줄에 1-기반 번호를 매긴 프롬프트 텍스트(전이 — LLM 입력용, 영속 금지)."""
    return "\n".join(f"{i}: {line}" for i, line in enumerate(lines, start=1))


def numbered_redaction(numbered: str, line_count: int) -> ObservedRedaction:
    """이 블록을 관측 사본에서 가리라는 표시 — 렌더와 표시가 한 자리에서 짝을 이룬다.

    영속 금지가 저장 축의 규율이라면 이건 관측 축의 같은 규율이다: 자막 줄이 프롬프트에 실리는 콜은
    트레이스에도 원문을 그대로 남긴다. 무엇이 자막 구간인지는 이 렌더를 만든 쪽만 정확히 알고,
    관측 층이 모양으로 추측하면 오누락이 곧 유출이다. 그래서 표시가 여기서 나간다.
    """
    return ObservedRedaction(text=numbered, label="자막", lines=line_count)


def verify_citations(
    citations: Sequence[Citation],
    lines: Sequence[str],
    *,
    segment_starts: Iterable[int | None] = (),
) -> CitationCheck:
    """인용을 입력 줄 대비 결정적 검증. 부재/불일치는 사전지식 의심.

    부합 = 인용 원문(`quote`)이 그 줄의 대사 부분에 글자 그대로 들어 있다. 여러 줄에 걸친 원문은 그 줄을
    포함해 **연달아 인용한 줄**의 대사를 이어 대조하고, 맞은 자리가 그 줄에 걸쳐야 한다(다른 줄 원문만 옮긴
    인용은 그 줄의 근거가 아니다).

    `segment_starts` = 새 구간이 시작되는 줄 번호(차회 예고 시작·잘라낸 엔딩 뒤 시작 — None은 무시). 이어
    붙이기는 한 구간 안에서만 한다. 경계를 가로질러야만 맞는 원문은 `segment_cross`로 떨어진다.

    대사 없는 줄을 가리킨 인용은 원문이 연달아 인용한 줄들의 글자로만 되어 있으면 판정에서 빠진다
    (`_silent_verdict`) — 남은 인용이 하나 이상이고 전부 맞아야 그라운딩이다. 남은 인용이 없으면
    `non_dialogue_only`다. 이어 붙이기에서 대사 없는 줄은 빈 줄로 낀다.
    """
    if not citations:
        return CitationCheck(
            verdicts=(),
            all_present=False,
            all_grounded=False,
            line_anchors=(),
            drop_reason=FactDropReason.NO_CITATIONS.value,
        )
    starts = sorted({start for start in segment_starts if start is not None})
    cited = {cite.line for cite in citations if 1 <= cite.line <= len(lines)}
    dialogue = {number: dialogue_line(lines, number) for number in cited}
    heads = _label_heads(lines, dialogue)
    silent = {number for number, spoken in dialogue.items() if not has_dialogue(spoken)}
    spoken = {number: "" if number in silent else text for number, text in dialogue.items()}
    verdicts = tuple(_verdict(cite, cited, spoken, heads, starts, lines, silent) for cite in citations)

    counted = [v for v in verdicts if v.judged]
    all_present = all(v.present for v in verdicts)
    all_grounded = bool(counted) and all(v.present and v.matches for v in counted)
    anchors = tuple(v.line for v in verdicts if v.present)
    failed = {v.reason for v in counted if not (v.present and v.matches)}
    reason = next((r for r in _REASON_ORDER if r in failed), "")
    if not counted:
        reason = FactDropReason.NON_DIALOGUE_ONLY.value
    return CitationCheck(
        verdicts=verdicts,
        all_present=all_present,
        all_grounded=all_grounded,
        line_anchors=anchors,
        drop_reason=reason,
        spoken_anchors=tuple(v.line for v in verdicts if v.present and v.matches),
    )


def has_dialogue(spoken: str) -> bool:
    """화자 표기를 뗀 줄(`spoken`)에 대조할 대사가 있는가 — 소리 묘사 괄호를 지운 뒤 대조 키가 남으면 참.

    소리 묘사는 안이 표기 꼴인 괄호다(「（うめき声）」·「(刺す音)」·「［銃声］」). 문장 꼴 괄호
    (「（何だ これ）」)는 대사로 남는다 — 혼잣말을 대사 없는 줄로 치면 그 줄 하나로 선 사실이 떨어진다.
    남은 것은 인용 대조와 같은 키(`match_key`)로 잰다: 그 키가 비는 줄(♪ 표지뿐인 줄, 가나만 든 괄호뿐이라
    읽기로 지워지는 줄)은 어떤 인용도 맞을 수 없으니 대사 없는 줄이다.
    """
    text = _SUBTITLE_TAGS.sub("", spoken or "")
    text = _PAREN_SEGMENT.sub(lambda m: "" if label_shaped(m.group(1).strip()) else m.group(0), text)
    return bool(match_key(text))


def _verdict(
    cite: Citation,
    cited: set[int],
    dialogue: dict[int, str],
    heads: _Heads,
    starts: Sequence[int],
    lines: Sequence[str],
    silent: set[int],
) -> CitationVerdict:
    """인용 1건 판정 — 줄 실재 → 대사 유무(없으면 판정에서 뺀다) → 원문 유무 → 같은 구간 이어 붙이기 대조 →
    (실패면) 사유 가르기."""
    if cite.line not in cited:
        return CitationVerdict(
            line=cite.line, present=False, matches=False, reason=FactDropReason.LINE_MISSING.value
        )
    if cite.line in silent:
        return _silent_verdict(cite, cited, heads, starts, lines)
    keys = _quote_keys(cite.quote, heads)
    if not keys:
        return CitationVerdict(
            line=cite.line, present=True, matches=False, reason=FactDropReason.QUOTE_MISSING.value
        )
    if any(_run_contains(key, cite.line, cited, dialogue, starts) for key in keys):
        return CitationVerdict(line=cite.line, present=True, matches=True)
    if keys[0] in heads.prefixes:
        # 원문이 인용 줄의 화자 표기 이름뿐이다(괄호 없이 옮긴 꼴 — 맨 앞 키는 아무것도 떼지 않은 원문 키다).
        # 괄호째 옮긴 표기와 같은 「표기뿐」이라 원문 없음으로 센다: 불일치로 세면 이름 공개 사실이 표기
        # 이름을 근거로 든 건수가 번역·의역 건수에 섞여, 기록만 보고는 지시문의 어느 쪽을 고칠지 갈리지
        # 않는다.
        reason = FactDropReason.QUOTE_MISSING
    elif starts and any(_run_contains(key, cite.line, cited, dialogue, ()) for key in keys):
        reason = FactDropReason.SEGMENT_CROSS
    elif _spans_uncited_neighbour(keys, cite.line, cited, lines, starts):
        reason = FactDropReason.UNCITED_NEIGHBOUR
    else:
        reason = FactDropReason.QUOTE_MISMATCH
    return CitationVerdict(line=cite.line, present=True, matches=False, reason=reason.value)


def _silent_verdict(
    cite: Citation, cited: set[int], heads: _Heads, starts: Sequence[int], lines: Sequence[str]
) -> CitationVerdict:
    """대사 없는 줄 인용 1건 판정 — 원문이 비었거나, 그 줄과 연달아 인용한 줄들(같은 구간)의 줄 전체 글자
    (표기·소리 묘사·대사)에 들어 있으면 판정에서 뺀다.

    그 줄 자신의 표기·소리 묘사를 옮긴 원문, 표기 줄과 함께 인용한 다음 줄 대사를 옮긴 원문이 여기서 빠진다.
    그 밖의 글자가 든 원문은 인용한 줄 어디에도 없는 원문이다 — 대사 줄 인용과 같이 실패로 세고, 사유도 같은
    순서로 가른다(구간을 가로질러야 있으면 `segment_cross`, 인용 안 한 이웃 줄에 있으면 `uncited_neighbour`,
    아니면 `quote_mismatch`).
    """
    keys = _quote_keys(cite.quote, heads)
    if not keys or _in_raw_run(keys, cite.line, cited, lines, starts):
        return CitationVerdict(line=cite.line, present=True, matches=False, judged=False)
    if starts and _in_raw_run(keys, cite.line, cited, lines, ()):
        reason = FactDropReason.SEGMENT_CROSS
    elif _in_raw_run(keys, cite.line, cited | _near(cite.line, lines, starts), lines, starts):
        reason = FactDropReason.UNCITED_NEIGHBOUR
    else:
        reason = FactDropReason.QUOTE_MISMATCH
    return CitationVerdict(line=cite.line, present=True, matches=False, reason=reason.value)


def _spans_uncited_neighbour(
    keys: Sequence[str], line: int, cited: set[int], lines: Sequence[str], starts: Sequence[int]
) -> bool:
    """인용 안 한 이웃 줄(같은 구간·앞뒤 `_NEIGHBOUR_REACH`줄)까지 이으면 맞는가 — 사유 가르기 전용(판정
    불변)."""
    pool = cited | _near(line, lines, starts)
    dialogue = {number: dialogue_line(lines, number) for number in pool if 1 <= number <= len(lines)}
    return any(_run_contains(key, line, pool, dialogue, starts) for key in keys)


def _near(line: int, lines: Sequence[str], starts: Sequence[int]) -> set[int]:
    """`line` 앞뒤 `_NEIGHBOUR_REACH`줄 가운데 같은 구간에 있는 줄 번호."""
    segment = bisect_right(starts, line)
    return {
        number
        for number in range(line - _NEIGHBOUR_REACH, line + _NEIGHBOUR_REACH + 1)
        if 1 <= number <= len(lines) and bisect_right(starts, number) == segment
    }


@dataclass(frozen=True)
class _Heads:
    """인용 줄들의 화자 표기 머리 — 원문에서 지울 표기 문자열과, 원문 앞에 괄호 없이 붙은 표기 이름의 키."""

    texts: tuple[str, ...]  # 괄호째 표기(NFKC) — 원문 어디에 끼어 있어도 지운다
    prefixes: tuple[str, ...]  # 표기 이름의 대조 키 — 원문 키의 **맨 앞**에 있을 때만 뗀 판을 하나 더 본다


def _label_heads(lines: Sequence[str], dialogue: dict[int, str]) -> _Heads:
    """인용 줄들의 화자 표기 머리(줄에서 대사 부분을 뺀 앞쪽) — 원문에 같이 옮겨진 표기를 지울 재료.

    대조용으로 태그·대시·공백을 걷고 NFKC로 접는다. 끊긴 표기의 뒷줄은 대사가 줄 중간에서 시작하므로 머리가
    「カルステン）」처럼 표기의 뒷조각이다 — 그대로 지울 재료가 된다. 모델은 표기를 괄호 없이 대사 앞에 붙여
    옮기기도 한다(「ゼクス まだ来ないのか」) — 그 이름 키는 원문 맨 앞에서만 떼어 본다(대사 안의 같은 이름은
    대사다).
    """
    texts: set[str] = set()
    prefixes: set[str] = set()
    for number, spoken in dialogue.items():
        raw = lines[number - 1] or ""
        head = raw[: len(raw) - len(spoken)]
        folded = unicodedata.normalize("NFKC", _SUBTITLE_TAGS.sub("", head)).strip()
        folded = folded.lstrip(_HEAD_LEAD).strip()
        if not folded:
            continue
        texts.add(folded)
        prefixes.update(key for key in (_letters(folded), match_key(folded)) if key)
    # 긴 머리부터 지운다 — 긴 표기 안의 짧은 표기가 먼저 지워져 조각이 남지 않게.
    return _Heads(
        texts=tuple(sorted(texts, key=len, reverse=True)),
        prefixes=tuple(sorted(prefixes, key=len, reverse=True)),
    )


def _quote_keys(quote: str, heads: _Heads) -> tuple[str, ...]:
    """인용 원문의 대조 키 후보 — 줄 머리 표기와 원문에 끼어 옮겨진 인용 줄들의 표기를 지운 키, 그리고 그 키가
    표기 이름으로 시작하면 그 이름을 뗀 키. 후보는 모두 원문에서 글자를 지우기만 한 것이라, 어느 후보가 맞든
    인용 줄에 없는 글자가 생기지는 않는다(대사가 화자 자신의 이름으로 시작하는 줄을 위해 뗀 판만 보지 않는다).
    """
    text = unicodedata.normalize("NFKC", strip_speaker_tag(_SUBTITLE_TAGS.sub("", quote or "")))
    for head in heads.texts:
        text = text.replace(head, "")
    base = match_key(text)
    keys = [base] + [base[len(name) :] for name in heads.prefixes if base.startswith(name)]
    return tuple(dict.fromkeys(key for key in keys if key))


def _run_contains(
    quote: str, line: int, cited: set[int], dialogue: dict[int, str], starts: Sequence[int]
) -> bool:
    """`line`을 포함해 연달아 인용한 줄(같은 구간)의 대사를 이은 키에 원문이 있고, 맞은 자리가 그 줄에
    걸치나."""
    first, last = _run_bounds(line, cited, starts)
    joined = ""
    own = (0, 0)
    for number in range(first, last + 1):
        part = match_key(dialogue[number])
        if number == line:
            own = (len(joined), len(joined) + len(part))
        joined += part
    if own[0] == own[1]:
        return False  # 그 줄에 대사가 없다(표기만 있는 줄) — 그 줄의 근거가 될 원문이 없다
    if len(quote) < min(_QUOTE_MIN_CHARS, own[1] - own[0]):
        return False
    at = joined.find(quote)
    while at != -1:
        if at < own[1] and at + len(quote) > own[0]:
            return True
        at = joined.find(quote, at + 1)
    return False


def _run_bounds(line: int, cited: set[int], starts: Sequence[int]) -> tuple[int, int]:
    """`line`을 포함해 `cited`에서 연달아 이어지는 줄(같은 구간)의 첫 줄·끝 줄 번호."""
    segment = bisect_right(starts, line)
    first = line
    while first - 1 in cited and bisect_right(starts, first - 1) == segment:
        first -= 1
    last = line
    while last + 1 in cited and bisect_right(starts, last + 1) == segment:
        last += 1
    return first, last


def _in_raw_run(
    keys: Sequence[str], line: int, cited: set[int], lines: Sequence[str], starts: Sequence[int]
) -> bool:
    """원문 키 하나라도 `line`을 포함해 연달아 인용한 줄(같은 구간)의 **줄 전체**(표기·소리 묘사 포함)를 이은
    글자에 있는가.

    줄은 괄호 읽기를 지운 키와 지우지 않은 키 두 벌로 잇는다. 읽기 제거는 가나만 든 괄호를 통째로 지우므로
    지운 키만 보면 「（エレン）」 같은 가타카나 표기 줄이 빈 글자가 되어, 표기 이름만 옮긴 원문이 그 줄에 없는
    원문으로 읽힌다. 지우지 않은 키만 보면 읽기를 빼고 옮긴 대사(「呪術高専」)가 「呪術じゅじゅつ高専」에
    없다.
    """
    first, last = _run_bounds(line, cited, starts)
    numbers = range(first, last + 1)
    joined = (
        "".join(match_key(lines[number - 1]) for number in numbers),
        "".join(match_key(lines[number - 1], drop_readings=False) for number in numbers),
    )
    return any(key in text for key in keys for text in joined)


def match_key(text: str, *, drop_readings: bool = True) -> str:
    """원문 대조 키 — 자막 태그·괄호 읽기를 지우고 NFKC·소문자로 접은 뒤 글자(문자·숫자·결합 부호)만 남긴다.

    모델이 옮기면서 흔히 갈리는 것(전각·반각, 말줄임표, 공백 유무)만 흡수하고, 글자 자체가 다르면(번역·의역·
    로마자) 떨어진다. 일본어 장음 부호(ー)·반복 부호(々)는 문자 범주라 남는다. 지우는 것은 양쪽에서 같이
    지우므로 없는 글자가 생기지는 않는다. 사실 서술이 대사를 옮겼는지 보는 검사
    (`pipeline.subtitle.source_copy`)도 같은 키로 접는다 — 인용 대조가 「같은 글자」로 보는 차이와 옮김 검사가
    흡수하는 차이가 갈리지 않게.

    `drop_readings=False`는 괄호 읽기를 지우지 않은 키다 — 가나만 든 괄호를 통째로 지우면 「（エレン）」 같은
    가타카나 표기도 사라진다. 옮김 검사도 서술 쪽에 이 키를 더 본다(가나만으로 된 대사를 괄호에 넣어 옮긴
    서술을 읽기로 지워 놓치지 않게).
    """
    folded = unicodedata.normalize("NFKC", _SUBTITLE_TAGS.sub("", text or ""))
    return _letters(_READING.sub("", folded) if drop_readings else folded)


def _letters(text: str) -> str:
    """NFKC·소문자로 접은 뒤 문자·숫자·결합 부호만 — 공백·문장부호·기호를 지운다."""
    folded = unicodedata.normalize("NFKC", text).casefold()
    return "".join(ch for ch in folded if unicodedata.category(ch)[0] in "LNM")


def content_matches(claim: str, line_text: str) -> bool:
    """claim 내용이 그 줄과 부합하는지. claim 토큰이 정규화 줄에 부분 포함되는 비율로 판정.

    한국어 조사 부착(카이토→카이토가·정체→정체를)·영문 어미 변화를 흡수하려 정확 토큰 일치가 아니라
    **부분 포함**(substring)을 쓴다. `_TOKEN_MIN_LEN`으로 짧은 토큰 오탐을 억제한다.

    ⚠️ claim이 비었거나 유의미 토큰 0이면 **부합 아님**(fail-safe — 그라운딩 게이트). 줄 번호만
    있고 내용 주장이 없으면 "줄 실재 = 그라운딩"으로 붕괴해 임의 실재 라인을 인용한 환각이 통과한다
    (과소검출=누출 방향, 역). 근거 없는 생성은 인용 부재로 드러나야 한다.
    """
    claim_tokens = _tokens(claim)
    if not claim_tokens:
        return False  # 내용 주장 없음(또는 유의미 토큰 0) = 그라운딩 불충분(fail-safe).
    line_norm = _normalize(line_text)
    if not line_norm:
        return False
    hits = sum(1 for token in claim_tokens if token in line_norm)
    return hits / len(claim_tokens) >= _MATCH_THRESHOLD


def _normalize(text: str) -> str:
    """정규화 문자열(소문자·기호→공백). 부분 포함 검사의 대상."""
    return re.sub(r"[^0-9a-z가-힣぀-ヿ一-鿿\s]", " ", text.lower())


def _tokens(text: str) -> frozenset[str]:
    """정규화 토큰 집합(짧은 토큰 배제 — 조사·기호 잡음 억제)."""
    return frozenset(t for t in _normalize(text).split() if len(t) >= _TOKEN_MIN_LEN)


# 문자 계열 판별 — 토큰 겹침 대조를 걸 수 있는 언어 축인지 가르는 결정적 술어. 언어 감지가 아니라
# **표기 문자가 같은 계열인가**만 본다(감지는 비결정 판단이라 게이트에 들일 수 없다). 일본어는
# 가나와 한자가 섞이므로 한 계열로 묶는다 — 갈라 놓으면 같은 줄이 문장마다 다른 계열이 된다.
_SCRIPT_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("hangul", re.compile("[가-힣ᄀ-ᇿ]")),
    ("kana_han", re.compile("[぀-ヿ一-鿿]")),
    ("latin", re.compile("[a-z]")),
)


def _dominant_script(text: str) -> str | None:
    """그 문자열의 지배 문자 계열(글자 수 최다). 판별 글자가 없으면 None."""
    normalized = unicodedata.normalize("NFC", text).lower()
    counts = [(name, len(pattern.findall(normalized))) for name, pattern in _SCRIPT_PATTERNS]
    name, best = max(counts, key=lambda item: item[1])
    return name if best > 0 else None


def same_script(claim: str, line_text: str) -> bool:
    """두 문자열이 같은 문자 계열인가 — 참일 때만 서술 대조를 추가로 건다(번역 경유 대조 금지)."""
    claim_script = _dominant_script(claim)
    return claim_script is not None and claim_script == _dominant_script(line_text)
