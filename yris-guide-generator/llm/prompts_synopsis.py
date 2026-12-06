"""자막 줄거리 프롬프트 — 줄거리·재작성·문장 검증 3종 + 구조화 출력 스키마 + 사용자 메시지 조립.

자막 원천 회차(위키 줄거리가 예고문뿐이거나 빈 회차)의 추출 입력이 될 영어 줄거리를 그 회차 자막에서
만든다. 세 콜은 용도가 갈린다: 줄거리(`subtitle:synopsis`)가 문장마다 근거 줄 번호를 달아 쓰고, 코드
검사·독립 검증에서 걸린 문장만 재작성(`subtitle:synopsis-rewrite`)으로 고치거나 버리고, 문장 검증
(`subtitle:synopsis-verify`)은 다른 회사 모델이 인용 줄과 그 앞뒤만 보고 문장마다 뒷받침 여부를 판정한다.

문면은 A/B 하네스(`evalset/ab/subtitle_synopsis`)에서 잰 줄거리·검증 프롬프트에 A/B 보고서가 짚은
오류원 대응을 더한 것이다. 개정 문면은
측정 전이라 파일럿 전에 다시 잰다.

기존 자막 프롬프트(`prompts_subtitle`)와 모듈을 나눈 이유: 버전이 콘텐츠 해시라 같은 모듈의 상수를
고치면 다른 콜의 해시까지 흔드는 것처럼 읽히고, 이 세 콜은 스키마 관례도 다르다.

⚠️ **줄거리 응답 스키마에는 reasoning 필드가 없다** — 파이프라인 관례(추론 필드를 맨 앞에)와 다르다.
A/B가 이 형태로 쟀고 줄거리 모델은 내부 사고(낮음)로 돈다. 측정하지 않은 형태로 바꾸면 A/B 수치가
실제 문면을 대표하지 않는다.

⚠️ 세 콜의 프롬프트에는 자막 원문이 실린다 — 관측 반출은 `llm.observation`이 용도 접두
`subtitle:synopsis`로 막는다(응답 포함). 이 모듈은 문자열을 조립할 뿐 로깅하지 않는다.
"""

from __future__ import annotations

import re
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from typing import Any

from llm.prompts_subtitle import Prompt

# ── 콜 용도(관측·사고 강도 표의 키) ─────────────────────────────────────
PURPOSE_SYNOPSIS = "subtitle:synopsis"
PURPOSE_REWRITE = "subtitle:synopsis-rewrite"
PURPOSE_VERIFY = "subtitle:synopsis-verify"
SYNOPSIS_PURPOSES: tuple[str, ...] = (PURPOSE_SYNOPSIS, PURPOSE_REWRITE, PURPOSE_VERIFY)

# 인용 줄 앞뒤로 검증기에 보여 줄 렌더 줄 수 — A/B 검증기 측정이 쓴 창 크기.
DEFAULT_CONTEXT_ROWS = 2
# 검증 사유 상한(영어). 가나·한자가 16자 이상 이어지면 잘라 낸다 — 사유는 저장되므로 원문 대사가 그
# 길이로 섞여 들어오는 길을 막는다(15자 이하는 이름·낱말 수준이다).
VERIFIER_REASON_MAX_CHARS = 200
# 저장소(`pipeline.subtitle.synopsis.store`)도 같은 패턴으로 원문 조각이 든 값을 거부한다.
LONG_JAPANESE_RUN = re.compile(r"[぀-ヿ㐀-鿿ｦ-ﾟ　-〿]{16,}")


# ── 입력 모양(사용자 메시지 조립 재료) ─────────────────────────────────
@dataclass(frozen=True)
class NameForm:
    """이름표의 허용 표기 하나 — 영문과 그 표기가 대사에 불린 원어 모양."""

    english: str
    japanese: str


@dataclass(frozen=True)
class NameTableRow:
    """이름표 한 줄 = 한 사람(그 사람의 허용 표기들). `shared`는 여러 인물이 함께 가진 표기만 든 줄이다.

    함께 가진 표기(성 하나를 가족이 공유하는 경우)는 누구를 가리키는지 원천이 세운 적이 없어 따로 한
    줄로 두고 그 사실을 붙인다 — 한 사람 줄에 섞으면 모델이 엉뚱한 사람에게 붙인다.
    """

    forms: tuple[NameForm, ...]
    shared: bool = False


@dataclass(frozen=True)
class RenderedLine:
    """모델에 보이는 자막 줄 하나 — 파이프라인 줄 번호, 화자 표시(없으면 빈 문자열), 본문.

    화자 표시는 이름표를 통과한 영문 이름이거나 회차 안에서 고정된 불투명 표지(`Voice 3`)다.
    """

    n: int
    speaker: str
    text: str


@dataclass(frozen=True)
class SynopsisInput:
    """한 회차 줄거리 콜의 입력 묶음 — 세 콜이 같은 묶음에서 메시지를 만든다.

    TMDB 회차 개요는 싣지 않는다 — TMDB 약관이 AI 입력 사용을 금지한다(표시 전용).
    """

    work_title: str
    episode: int
    name_table: tuple[NameTableRow, ...]
    lines: tuple[RenderedLine, ...]


@dataclass(frozen=True)
class SentenceToFix:
    """재작성 대상 문장 — 표시 id, 문장, 인용 줄, 걸린 결함 코드, 검증기 사유(있으면)."""

    id: str
    text: str
    lines: tuple[int, ...]
    problems: tuple[str, ...]
    verifier_reason: str = ""


@dataclass(frozen=True)
class VerifyItem:
    """검증 대상 문장 — 표시 id, 문장, 인용 줄, 확인할 고유명사(코드가 일본어 표기를 확정 못 한 낱말)."""

    id: str
    text: str
    lines: tuple[int, ...]
    terms: tuple[str, ...] = ()


# ── 시스템 문면 ───────────────────────────────────────────────────────
# 줄거리와 재작성이 같은 규칙을 지켜야 한다 — 재작성이 다른 규칙으로 고치면 고친 문장이 다음 검사에서
# 다른 이유로 걸린다. 규칙은 한 곳에 두고 두 문면이 같은 번호로 싣는다.
_RULES: tuple[str, ...] = ("""[비공개] 자막 줄거리 작성·재작성 공통 규칙 목록. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",)


def _numbered_rules() -> str:
    return " ".join(f"{index}) {rule}" for index, rule in enumerate(_RULES, start=1))


SYNOPSIS_SYSTEM = """[비공개] 한 회차 자막 줄로 근거 줄 번호를 단 영어 줄거리를 쓰는 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

REWRITE_SYSTEM = """[비공개] 검사에 걸린 줄거리 문장을 고치거나 버리는 재작성 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

VERIFY_SYSTEM = """[비공개] 줄거리 문장이 인용 자막 줄로 뒷받침되는지 판정하는 검증 system 프롬프트. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""


# ── 구조화 출력 스키마 ─────────────────────────────────────────────────
# A/B가 잰 형태 그대로다(reasoning 없음 — 모듈 문면). `additionalProperties`는 OpenAI 엄격 모드가
# 요구하고 Gemini 방언 변환이 떨어뜨린다 — 잉여 키 거부는 파서 몫이다.
SYNOPSIS_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "sentences": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "text": {"type": "string"},
                    "lines": {"type": "array", "items": {"type": "integer"}},
                },
                "required": ["text", "lines"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["sentences"],
    "additionalProperties": False,
}

FIX_REWRITE = "rewrite"
FIX_DROP = "drop"

REWRITE_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "fixes": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "id": {"type": "string"},
                    "action": {"type": "string", "enum": [FIX_REWRITE, FIX_DROP]},
                    "text": {"type": "string"},
                    "lines": {"type": "array", "items": {"type": "integer"}},
                },
                "required": ["id", "action", "text", "lines"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["fixes"],
    "additionalProperties": False,
}

VERDICT_SUPPORTED = "supported"
VERDICT_UNSUPPORTED = "unsupported"

VERDICT_SCHEMA: dict[str, Any] = {
    "type": "object",
    "properties": {
        "verdicts": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "id": {"type": "string"},
                    "verdict": {"type": "string", "enum": [VERDICT_SUPPORTED, VERDICT_UNSUPPORTED]},
                    "reason": {"type": "string"},
                },
                "required": ["id", "verdict", "reason"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["verdicts"],
    "additionalProperties": False,
}


# ── 결함 코드 → 재작성 지시 ───────────────────────────────────────────
# 코드 검사와 독립 검증이 문장에 다는 사유 코드의 영어 풀이. 재작성 콜이 무엇을 고칠지 아는 유일한 통로라
# 어휘가 여기서 닫힌다 — 모르는 코드는 조립에서 거부한다(빈 지시로 재작성하면 같은 문장이 돌아온다).
DEFECT_UNSUPPORTED = "unsupported"
DEFECT_HINTS: Mapping[str, str] = {
    "citation_invalid": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "uncited": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "quote_mark": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "line_ref_in_text": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "meta_mention": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "voice_marker": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "non_latin": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "roster_name_leak": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "out_of_table_name": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "future_term": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "term_unverified": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "unrevealed_surface": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "raw_overlap": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    "shared_name_join": """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
    DEFECT_UNSUPPORTED: """[비공개] 결함 코드별 재작성 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
}


def defect_hint(code: str) -> str:
    """결함 코드의 영어 지시. 모르는 코드는 거부한다(어휘가 갈리면 재작성 지시가 비어 같은 문장이 온다)."""
    try:
        return DEFECT_HINTS[code]
    except KeyError:
        raise ValueError(f"재작성 지시가 없는 결함 코드: {code!r}") from None


# ── 사용자 메시지 조립 ─────────────────────────────────────────────────
def name_table_lines(rows: Sequence[NameTableRow]) -> list[str]:
    """한 줄 = 한 사람. 허용 표기를 `English — 日本語`로, 여럿이면 `; `로 잇는다(함께 가진 표기는 표시)."""
    out = []
    for row in rows:
        line = "; ".join(f"{form.english} — {form.japanese}" for form in row.forms)
        if row.shared:
            line += " (not tied to a specific person)"
        out.append(line)
    return out


def render_line(line: RenderedLine) -> str:
    """렌더 줄 하나의 프롬프트 표기 — `n: [화자] 본문`(관측 마스킹 표시도 같은 표기로 대조한다)."""
    speaker = f"[{line.speaker}] " if line.speaker else ""
    return f"{line.n}: {speaker}{line.text}"


def _header(inp: SynopsisInput) -> list[str]:
    table = name_table_lines(inp.name_table)
    return [
        f"[Episode]\n{inp.work_title} episode {inp.episode}",
        "[Name table] (one person per line unless marked shared; allowed forms separated by '; ')\n"
        + ("\n".join(table) if table else "(none)"),
    ]


def user_message(inp: SynopsisInput) -> str:
    """줄거리 콜 사용자 메시지 — 회차·이름표·렌더 줄 순서."""
    parts = _header(inp)
    parts.append("[Subtitle lines]\n" + "\n".join(render_line(line) for line in inp.lines))
    return "\n\n".join(parts)


def rewrite_user(inp: SynopsisInput, items: Sequence[SentenceToFix]) -> str:
    """재작성 콜 사용자 메시지 — 줄거리 메시지를 **그대로 앞에** 두고 고칠 문장만 뒤에 붙인다.

    앞부분이 바이트까지 같아야 provider의 접두 캐시가 걸린다(같은 회차 자막을 다시 읽는 비용). 검증기
    사유는 원문 조각을 잘라 낸 뒤에만 싣는다.
    """
    if not items:
        raise ValueError("고칠 문장 없이 재작성을 부르지 않는다")
    blocks = []
    for item in items:
        problems = "; ".join(defect_hint(code) for code in item.problems)
        reason = clip_verifier_reason(item.verifier_reason)
        if reason:
            problems += f" (check note: {reason})"
        cites = ", ".join(str(n) for n in item.lines) or "(none)"
        blocks.append(f"### {item.id}\nSentence: {item.text}\nCited lines: {cites}\nProblems: {problems}")
    return user_message(inp) + "\n\n[Sentences to fix]\n" + "\n\n".join(blocks)


def excerpt(
    lines: Sequence[RenderedLine], cited: Sequence[int], *, context_rows: int = DEFAULT_CONTEXT_ROWS
) -> list[str]:
    """인용 줄 ± `context_rows` 렌더 줄(렌더 순서 기준). 인용 줄은 `>`, 떨어진 구간 사이는 「…」.

    렌더 밖 번호(꼬리·복습으로 뺀 줄·없는 번호)는 끝에 따로 적는다 — 검증기가 없는 줄을 본 것처럼
    판정하지 않게.
    """
    position = {line.n: index for index, line in enumerate(lines)}
    wanted: set[int] = set()
    for n in cited:
        if n in position:
            center = position[n]
            wanted.update(range(max(0, center - context_rows), min(len(lines), center + context_rows + 1)))
    out: list[str] = []
    previous: int | None = None
    cited_set = set(cited)
    for index in sorted(wanted):
        if previous is not None and index != previous + 1:
            out.append("  …")
        line = lines[index]
        mark = ">" if line.n in cited_set else " "
        out.append(f"{mark} {render_line(line)}")
        previous = index
    absent = [n for n in cited if n not in position]
    if absent:
        out.append(f"  (cited but not in the subtitle lines: {', '.join(str(n) for n in absent)})")
    return out


def verifier_user(
    inp: SynopsisInput, items: Sequence[VerifyItem], *, context_rows: int = DEFAULT_CONTEXT_ROWS
) -> str:
    """검증 콜 사용자 메시지 — 회차·이름표 + 항목마다 문장·인용·발췌(·확인할 고유명사).

    회차 전체를 싣지 않는다: 검증기는 인용 줄과 그 앞뒤만 보고 판정해야 「인용이 문장을 뒷받침하는가」를
    재는 것이 된다(A/B 검증기 측정과 같은 창).
    """
    if not items:
        raise ValueError("검증할 문장 없이 검증을 부르지 않는다")
    parts = _header(inp)
    blocks = []
    for item in items:
        cites = ", ".join(str(n) for n in item.lines)
        block = f"### {item.id}\nSentence: {item.text}\nCites: {cites}\n"
        if item.terms:
            block += f"Proper nouns to confirm: {', '.join(item.terms)}\n"
        block += "Lines:\n" + "\n".join(excerpt(inp.lines, item.lines, context_rows=context_rows))
        blocks.append(block)
    parts.append("[Items]\n" + "\n\n".join(blocks))
    return "\n\n".join(parts)


def clip_verifier_reason(text: str) -> str:
    """검증 사유 정리 — 가나·한자 16자 이상 연속은 「[…]」로, 전체는 200자로 자른다(저장되는 값이다)."""
    return LONG_JAPANESE_RUN.sub("[…]", text or "").strip()[:VERIFIER_REASON_MAX_CHARS]


class SynopsisPromptStore:
    """자막 줄거리 프롬프트 스토어 — 세 콜의 시스템 문면(버전 = 콘텐츠 해시)."""

    def synopsis_system(self) -> Prompt:
        return Prompt(text=SYNOPSIS_SYSTEM)

    def rewrite_system(self) -> Prompt:
        return Prompt(text=REWRITE_SYSTEM)

    def verify_system(self) -> Prompt:
        return Prompt(text=VERIFY_SYSTEM)

    def versions(self) -> dict[str, str]:
        """세 문면의 버전(용도 → 해시) — 줄거리 행과 입력 해시에 함께 싣는 값."""
        return {
            PURPOSE_SYNOPSIS: self.synopsis_system().version,
            PURPOSE_REWRITE: self.rewrite_system().version,
            PURPOSE_VERIFY: self.verify_system().version,
        }
