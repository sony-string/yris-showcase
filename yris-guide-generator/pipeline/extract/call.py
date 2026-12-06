"""delta 추출 호출 — structured output + 추론-우선 CoT·라인 인용 + (회차×블록) 1콜(task 1).

콜 예산 = **(회차×블록)당 1콜**. 파싱·의미 검증 실패면 결정적 재호출 K회 후에도
남을 때만 격리한다(파싱·검증 실패 정책 — 빈 delta '성공' 금지). LLM 호출은 `llm/` 경계 뒤
무상태 단발(LLM 호출은 무상태 단발)·모델 주입(코드 기본값 금지)·structured output 강제.

**순수**: 이 모듈은 DB에 접근하지 않는다(추출 모듈 순수 호출 진입점의 일부 — 러너
소비). 회차 스탬프·버전 관리·영속은 노드 몫이다. LLM 출력 회차 숫자는 어떤 축으로도 안 쓴다(회차 좌표는 코드
스탬프).
"""

from __future__ import annotations

import json
from dataclasses import dataclass, replace
from typing import TYPE_CHECKING

from llm.block_catalog import render_definition
from llm.prompts_extract import EXTRACTION_DELTA

from pipeline.extract.errors import GroundingViolation, LlmCallError, SchemaViolation
from pipeline.extract.grounding import GroundedDelta, render_numbered, validate_grounding
from pipeline.extract.repair import (
    Decision,
    Finding,
    ScoreVerdict,
    render_previous_output,
    render_repair_notes,
)
from pipeline.extract.schema import (
    _NO_CONTINUATION_LABEL,
    delta_output_schema,
    parse_extraction,
)

if TYPE_CHECKING:
    from collections.abc import Sequence

    from llm.client_extract import StructuredExtractionClient

    from pipeline.extract.grounding import GroundingOutcome
    from pipeline.extract.schema import RawExtraction
    from pipeline.extract.vocab import Block


@dataclass(frozen=True)
class ExtractionInput:
    """한 (회차×블록) 추출 콜의 입력(전이 — 픽스처 주입, 상류 실행 결합 금지).

    `lines`는 살균된 줄거리 줄(1-기반 라인 = lines[N-1]) — 그라운딩 앵커. `registry_context`는
    레지스트리 스냅샷을 프롬프트에 노출하는 렌더(레지스트리 경유 원칙 — LLM이 기존 키 재사용하도록; 실제
    민팅은
    코드가 결정적으로). 원문은 콜 경계 밖으로 영속되지 않는다(라인 번호만 남는다).
    """

    block: Block
    lines: Sequence[str]
    registry_context: str = ""
    # 아직 종결되지 않은 지속 사건(전투) 렌더 — 기존 키·명칭·시작 회차. 이 목록이 없으면 모델은
    # 이전 회차에 시작된 사건을 볼 방법이 없어, 종결을 새 사건으로 내거나 아예 내지 않는다.
    open_threads: str = ""
    # 주제 키 블록에서 이전 회차들이 이미 다룬 주제어 렌더 — 제목·첫 등장 회차. 레지스트리 스냅샷
    # 렌더는 엔티티만 담아, 단서·설정·타임라인 같은 주제 키 블록에는 「이 작품이 이미 무엇을 다뤘나」를
    # 알려 주는 채널이 하나도 없었다. 주제 키는 주제어 슬러그에서 결정적으로 나오므로, 같은 대상을
    # 다른 표현으로 부르면 그 순간 별개 카드로 영구 분열한다(실측 — 같은 보물이 두 카드, 같은 설정이
    # 세 카드).
    known_topics: str = ""
    # 엔티티 키 카드 블록에서 이전 회차들이 이미 적은 항목 렌더 — 이름·요지. 레지스트리 렌더는
    # 이름과 종류만 실어, 모델이 「같은 능력의 다른 측면인가 새 능력인가」를 판별할 재료가 없었다
    # (실측 — 1화 능력의 다른 표현이 2화에서 새 카드로 갈렸다). 요지가 보이면 같은 대상 판단이
    # 이름 재사용으로 이어지고, 그 이름이 같은 키로 민팅된다.
    known_entries: str = ""
    # 위 렌더와 **같은 목록의 라벨 원본**(주제 키 블록 전용). 렌더는 사람이 읽는 문면이고 이쪽은
    # 응답 스키마의 지목 열거로 들어간다 — 강화·소멸이 「무엇을 이어받는가」를 이 라벨로 지목하면
    # 코드가 그 라벨의 기존 키를 쓴다. 지목 채널이 없던 동안 재사용 수단은 「같은 제목을 글자
    # 그대로 다시 쓰기」뿐이었고, 표현이 흔들리는 순간 새 키로 갈렸다(실측).
    topic_candidates: tuple[str, ...] = ()
    # 「이미 적은 항목」 목록의 이름 원본(능력표 전용) — 응답의 `used_known` 열거로 들어간다. 이번
    # 회차에 쓰였지만 새 사실이 없는 항목을 모델이 이 이름으로 보고하면 코드가 그 키에 사용 기록을
    # 남기고, 물질화의 최근 창이 그 능력을 「이번 회차 능력」으로 싣는다.
    known_names: tuple[str, ...] = ()
    # 재생성 전용 — 직전 심판 finding의 수리 지향 지적 렌더(`repair.render_repair_notes`). 빈 값 =
    # 첫 생성(수리 섹션 미탑재). 계약: `repair_note`는 "지휘자의 재생성 프롬프트 입력"이다 — 이 필드가
    # 그 입력 자리다(미탑재면 재생성이 같은 프롬프트 재시도로 퇴화한다 — 1화 실측).
    repair_notes: str = ""
    # 재생성 전용 — 직전 산출(그라운딩 통과 delta) 직렬화 렌더(`repair.render_previous_output`).
    # 지적과 함께 실려야 "지적 항목만 수정, 나머지 유지"가 성립한다(critique-and-revise) — 산출 없이
    # 지적만 실으면 백지 재추출이라 비지적 사실까지 churn한다. 빈 값 = 첫 생성(섹션 미탑재).
    previous_output: str = ""
    # 재시도 전용 — 직전 응답이 형식 규칙(지목↔종류 정합 등) 위반으로 **통째로 거부된 사유**. 빈 값 = 첫
    # 시도(섹션 미탑재). 같은 입력을 그대로 다시 보내던 동안 모델은 같은 위반을 되풀이했다(실측 41화
    # 추론 보드 — 두 잡에 걸쳐 4번 모두 같은 지목 없는 강화). 심판 재생성 칸(직전 산출·지적)과 가른다:
    # 재생성 도중의 재시도가 그 칸을 덮으면 심판 지적이 사라진다.
    rejection_notes: str = ""
    # 이름·주제어 어휘 — 이 작품이 지금까지 본 원문·레지스트리 이름·이미 다룬 항목의 낱말(casefold).
    # 주어지면 그라운딩이 delta 이름과 주제어 필드의 고유명 토큰을 이 어휘 ∪ 입력 줄에 대조한다.
    # None = 검사 없음(픽스처 경로 하위호환).
    name_vocabulary: frozenset[str] | None = None


NAME_GROUNDING_CRITERION = "name_grounding"


def _name_findings(outcome: GroundingOutcome) -> ScoreVerdict:
    """어휘 검사 실패 → 수리 지향 지적(결정적) — 심판 없이 재생성 프롬프트의 같은 슬롯에 실린다."""
    findings = [
        Finding(
            criterion=NAME_GROUNDING_CRITERION,
            target=f"{u.delta.entity_kind.value}:{u.delta.name}",
            reason=(
                f"{'주제어' if u.slot == 'topic' else '이름'}의 낱말 {', '.join(repr(t) for t in u.tokens)}"
                "이(가) 줄거리·이 작품의 지금까지 원문·기존 항목 어디에도 없다(사전지식)"
            ),
            repair_note="""[비공개] 이름 근거 지적의 재생성 수리 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
        )
        for u in outcome.unsupported_names
    ]
    return ScoreVerdict(decision=Decision.FAIL, confidence=1.0, findings=tuple(findings))


def _with_unsupported(outcome: GroundingOutcome) -> GroundingOutcome:
    """수리 콜의 「직전 산출」용 — 어휘 검사에 걸린 항목도 근거 라인째 싣는다(사실은 유지, 이름만 수정)."""
    return replace(
        outcome,
        grounded=outcome.grounded
        + tuple(GroundedDelta(delta=u.delta, citations=u.citations) for u in outcome.unsupported_names),
    )


def _build_user(inp: ExtractionInput) -> str:
    """user 메시지 — **블록 의미 정의** + 줄 번호 매긴 줄거리 + 레지스트리 스냅샷 컨텍스트.

    블록 신호가 슬러그 한 줄뿐이던 자리에 카탈로그 정의(담는 것·담지 않는 것·블록 경계)를 싣는다.
    같은 원문에서 같은 콜 구조로 10블록을 뽑으므로, 무엇이 그 블록 소관이 아닌지를 말해 주지 않으면
    사건 서술이 설정·단서 자리로 흘러든다(실측). 정의는 카탈로그 하나가 정본이라 여기서 문면을
    다시 적지 않는다.

    system은 전 블록 공용 규율(추론-후-답변·그라운딩·언어·엔티티)만 유지한다 — 블록마다 달라지는
    것은 user 자리에 둬야 한 벌의 공용 프롬프트가 블록 지시로 오염되지 않는다.

    진행 중인 사건 목록도 여기 실린다(지속 사건 블록에만 주어진다). 이전 회차에 시작돼 아직 끝나지
    않은 항목을 보여 주지 않으면, 종결 서술이 원문에 있어도 그 블록에서 종결 delta가 나오지 않는다.

    이미 다룬 항목 목록은 주제 키 블록의 같은 자리다. 레지스트리 스냅샷 섹션은 엔티티만 담아서,
    주제어로 키가 갈리는 블록에는 기존 항목을 보여 주는 채널이 없었다 — 목록이 **블록별로** 주어져
    다른 블록의 항목이 섞여 들어오지 않는다(블록 경계 규율과 같은 폭).

    재생성 콜은 직전 산출 → 직전 심판 지적 순서로 섹션이 뒤에 붙는다(critique-and-revise) —
    지적 해소가 재생성의 존재 이유고, 직전 산출이 "나머지 유지"의 기준면이다.
    """
    parts = [
        render_definition(inp.block.value),
        "",
        "[줄거리 — 줄 번호 근거]",
        render_numbered(inp.lines),
    ]
    if inp.registry_context.strip():
        parts += [
            "",
            # 다른 두 채널(진행 중 사건·이미 다룬 항목)과 같은 문면이다 — 셋 다 「같은 대상이면 아래
            # 이름을 그대로 쓴다」로 통일한다. 종전 문면은 「기존 키 재사용」이었는데, 키를 쓰라고
            # 하면서 키를 적을 자리를 안 주니 모델이 이름 자리에 키를 적었다.
            """[비공개] 이미 등장한 인물·대상 목록 섹션 머리말과 사용 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.registry_context,
        ]
    if inp.known_entries.strip():
        parts += [
            "",
            # 이름만으로는 「같은 대상의 다른 표현」을 판별할 수 없어 요지를 병기한다(실측 — 능력표가
            # 같은 능력을 회차를 건너 다른 이름의 새 카드로 세웠다).
            """[비공개] 이미 적은 항목 목록 섹션 머리말과 강화·used_known 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.known_entries,
        ]
    if inp.open_threads.strip():
        parts += [
            "",
            # 종결 delta 대신 항목의 두 표시(fought·concluded)로 이어짐·끝남을 말한다 — 「끝났으면
            # 종결 delta」 문면 아래에서는 국면이 정리된 회차마다 결판이 찍히고 다음 회차의 종결이 새
            # 카드가 됐다(실측 진격거 전투 5개 분할). 종료로 기록된 사건이 이어지면 같은 이름으로
            # 잇는다 — 종료 회차를 옮기는 것은 코드 몫이다.
            """[비공개] 진행 중인 사건 목록 섹션 머리말과 fought·concluded 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.open_threads,
        ]
    if inp.known_topics.strip():
        parts += [
            "",
            # 종전 문면은 「같은 제목을 그대로 쓴다」였다 — 재사용 수단이 문자열 일치뿐이라 표현이
            # 조금만 흔들려도 새 키로 갈렸다. 지금은 응답에 지목 자리가 따로 있으므로 제목은 자유롭게
            # 쓰되 지목으로 대상을 가리키게 한다(제목 표현과 키 정체성을 분리).
            """[비공개] 이미 다룬 항목 목록 섹션 머리말과 continues 지목 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.known_topics,
        ]
    if inp.previous_output.strip():
        parts += [
            "",
            """[비공개] 직전 산출 섹션 머리말과 수정 범위 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.previous_output,
        ]
    if inp.repair_notes.strip():
        parts += [
            "",
            """[비공개] 직전 심판 지적 섹션 머리말과 재추출 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.repair_notes,
        ]
    if inp.rejection_notes.strip():
        # 맨 끝이다 — 재시도 프롬프트가 「첫 프롬프트 + 꼬리」 모양이어야 재생성 섹션 순서가 흔들리지
        # 않는다. 사실을 빼거나 사건 없음으로 빠지는 도피를 막는 문구가 핵심이다: 규칙만 맞추려는 모델은
        # 지적된 항목을 통째로 지운다.
        parts += [
            "",
            """[비공개] 직전 응답 거부 사유 섹션 머리말과 재시도 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
            inp.rejection_notes,
        ]
    return "\n".join(parts)


def call_and_parse(
    client: StructuredExtractionClient,
    *,
    model: str,
    inp: ExtractionInput,
) -> RawExtraction:
    """1콜 — structured output 호출 + 파싱·구조 검증. 실패는 예외 승격(빈 응답 '성공' 금지).

    `model`은 잡 설정 주입값(코드 기본값 금지). 파싱 실패 = SchemaViolation, 호출 실패 =
    LlmCallError. 재호출·격리 판정은 상위(`generate_grounded`)가 한다.
    """
    try:
        raw_text = client.complete_structured(
            model=model,
            system=EXTRACTION_DELTA.text,
            user=_build_user(inp),
            schema=delta_output_schema(inp.block, inp.topic_candidates, inp.known_names),
            # 거부 사유를 실은 재시도는 관측 이름을 가른다 — 재시도 빈도를 따로 셀 수 있게(응답 대기 상한·
            # 사고 강도·본문 반출은 접두 판정이라 그대로다).
            purpose=f"extract:{inp.block.value}" + (":retry" if inp.rejection_notes.strip() else ""),
        )
    except LlmCallError:
        raise
    except Exception as exc:
        if getattr(exc, "aborts_run", False):
            # 런 전체가 멈춰야 하는 사유(콜 예산 소진·provider 계정 차단)는 호출 실패로 감싸지 않는다 —
            # 감싸면 표식이 사라져 재호출 K회가 같은 차단을 다시 맞고, 그 단위가 격리로 접혀 차단이
            # 「추출 격리율」로 위장된다.
            raise
        raise LlmCallError(f"structured output 호출 실패: {_failure_label(exc)}") from exc
    if not raw_text or not raw_text.strip():
        raise LlmCallError("빈 응답(구조화 산출 부재) — 빈 delta '성공' 금지(P9)")
    try:
        parsed = json.loads(raw_text)
    except json.JSONDecodeError as exc:
        raise SchemaViolation(f"JSON 파싱 실패: {exc.msg}") from exc
    try:
        return parse_extraction(parsed, inp.block, inp.topic_candidates, inp.known_names)
    except SchemaViolation as exc:
        deltas = parsed.get("deltas") if isinstance(parsed, dict) else None
        if isinstance(deltas, list):
            exc.delta_count = len(deltas)
            exc.rejected_items = tuple(
                f"「{d['name']}」({d.get('kind', '?')})"
                for d in deltas
                if isinstance(d, dict) and isinstance(d.get("name"), str) and d["name"].strip()
            )
        raise


def _failure_label(exc: Exception) -> str:
    """호출 실패의 격리 사유 문면 — 예외 종류명 + 닫힌 어휘 속성(실패 사유·provider 코드)만.

    종류명만 남기면 「빈 응답(프롬프트 차단)」과 「용량 거부 소진」이 같은 한 줄이 되어, 다시 돌려도
    영원히 비는 단위와 다음 잡이 회복할 단위를 격리 사유에서 가를 수 없다. 예외 메시지·provider
    설명은 싣지 않는다 — 자유 문면이라 요청 일부가 되돌아올 수 있다.
    """
    parts = [type(exc).__name__]
    reason = getattr(exc, "reason", "")
    if isinstance(reason, str) and reason:
        parts.append(f"reason={reason}")
    code = getattr(exc, "provider_code", "")
    if isinstance(code, str) and code:
        parts.append(f"code={code}")
    return " ".join(parts)


def generate_grounded(
    client: StructuredExtractionClient,
    *,
    model: str,
    inp: ExtractionInput,
    retries: int,
) -> GroundingOutcome:
    """call_and_parse + 그라운딩 후처리 + 결정적 재호출 K회. 소진 시 예외(노드가 격리).

    재호출 트리거(결정적): ① 파싱 실패(SchemaViolation) ② 호출 실패(LlmCallError) ③ 근거 있는
    delta 0(barren — 빈 delta '성공' 금지). `retries`는 잡 설정 주입값(코드 기본값 금지 — 노드가
    config로 공급). 통과 시 근거 없는 delta는 격리분으로 분리돼 결과에 담긴다(모델 사전지식 근거 금지).

    **명시된 사건 없음은 barren이 아니다**: 모델이 "이번 회차엔 이 블록이 담을 사실이 없다"고
    선언하면 0건 그대로 돌려준다. 둘을 같은 실패로 묶으면 사건이 없던 회차와 사실을 놓친 회차가
    같은 격리로 남아, 지표에서 진짜 누락을 찾을 수 없다(실측).
    """
    if retries < 0:
        raise ValueError("retries는 0 이상이어야 한다")
    last_exc: Exception = GroundingViolation("근거 있는 delta 없음(barren)")
    note = ""
    rejected_with_facts = False
    for _attempt in range(retries + 1):  # 최초 1콜 + 재호출 retries회.
        # 직전 시도가 거부됐으면 그 사유를 싣는다 — 같은 입력을 되풀이하면 같은 위반이 되풀이된다.
        # 이름 수리 콜·그라운딩 검증에는 원래 입력을 쓴다(거부 사유 칸이 거기로 새지 않게).
        attempt_inp = replace(inp, rejection_notes=note) if note else inp
        try:
            extraction = call_and_parse(client, model=model, inp=attempt_inp)
        except SchemaViolation as exc:
            last_exc = exc
            note = _rejection_note(exc)
            rejected_with_facts = bool(exc.delta_count)
            continue
        except LlmCallError as exc:
            last_exc = exc  # 호출 실패는 알릴 사유가 없다 — 직전 사유는 그대로 둔다.
            continue
        outcome = _validate(extraction, inp)
        if outcome.unsupported_names:
            outcome = _repair_names(client, model=model, inp=inp, outcome=outcome)
        if not outcome.is_barren:
            return outcome
        if outcome.absence_declared and not (note and rejected_with_facts):
            return outcome
        if outcome.absence_declared:
            # 사실이 있던 응답이 거부된 뒤 「사건 없음」으로 빠진 재시도 — 규칙을 피하려고 사실을 버린
            # 것이다. 받으면 빈 버전이 저장돼 그 단위는 완료로 남고 다시 뽑히지 않는다(격리율에도 안 잡힌다).
            last_exc = GroundingViolation(
                "거부 사유를 받은 재시도가 사실을 버리고 사건 없음을 선언 — 격리(재추출 대상으로 남긴다)"
            )
            continue
        last_exc = GroundingViolation("근거 있는 delta 없음(barren) — 재호출/격리(P9)")
        note = _BARREN_NOTE
        rejected_with_facts = False
    raise last_exc


# 근거 있는 사실이 하나도 없던 응답 뒤의 재시도 사유(인용 줄·문구 불일치로 전부 버려진 경우).
_BARREN_NOTE = """[비공개] 근거 있는 사실이 하나도 없던 응답 뒤의 재시도 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
# 거부 사유 줄 수 상한 — 사유가 프롬프트를 잡아먹지 않게.
_MAX_REJECTION_LINES = 8
# 되돌려주는 직전 응답 항목 수 상한(블록 delta 상한보다 넉넉하게).
_MAX_REJECTED_ITEMS = 20


def _rejection_note(exc: SchemaViolation) -> str:
    """거부 예외 → 재시도에 싣는 사유 렌더(한 줄에 하나). 모델용 문장이 없으면 진단 메시지 한 줄.

    거부된 응답의 항목 목록도 싣는다 — 사유만 받은 재시도는 지적되지 않은 사실까지 버렸다(실측: 41화
    재현 4번 중 3번에서 사실 하나씩, 한 번은 다섯 중 셋). 본문 전체는 싣지 않는다: 형식상 유효한
    오지목까지 그대로 굳을 수 있어서, 무엇을 다시 내야 하는지 알 만큼만 이름과 종류로 되돌려준다.
    """
    lines = list(exc.problems) or [f"응답 형식 위반: {exc}"]
    rendered = [f"- {line}" for line in lines[:_MAX_REJECTION_LINES]]
    if exc.rejected_items:
        rendered.append(
            """[비공개] 거부된 직전 응답 항목 목록 머리말. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""
            + ", ".join(exc.rejected_items[:_MAX_REJECTED_ITEMS])
        )
    return "\n".join(rendered)


def _validate(extraction: RawExtraction, inp: ExtractionInput) -> GroundingOutcome:
    return validate_grounding(
        extraction, inp.lines, name_vocabulary=inp.name_vocabulary, block=inp.block
    )


def _repair_names(
    client: StructuredExtractionClient,
    *,
    model: str,
    inp: ExtractionInput,
    outcome: GroundingOutcome,
) -> GroundingOutcome:
    """이름·주제어 어휘 검사 실패의 **수리 콜 1회** — 직전 산출 + 결정적 지적을 실어 다시 뽑는다.

    한 번만 돈다: 지적이 결정적이라 두 번째 콜이 첫 콜보다 나을 이유가 없고, 콜 예산이 (회차×블록)당
    1콜 기준이다. 수리분이 더 낫지 않으면(걸린 항목 수가 줄지 않으면) 원 산출을 유지한다 — 걸린
    항목은 어느 쪽이든 격리분으로 남고 통과분만 저장된다. 수리 콜의 실패(파싱·호출)는 원 산출
    유지로 흡수한다(어휘 검사 하나 때문에 단위를 격리하지 않는다).
    """
    repair_inp = replace(
        inp,
        repair_notes=render_repair_notes(_name_findings(outcome)),
        previous_output=render_previous_output(_with_unsupported(outcome)),
    )
    try:
        repaired = _validate(call_and_parse(client, model=model, inp=repair_inp), inp)
    except (SchemaViolation, LlmCallError):
        return outcome
    if len(repaired.unsupported_names) < len(outcome.unsupported_names):
        return repaired
    return outcome
