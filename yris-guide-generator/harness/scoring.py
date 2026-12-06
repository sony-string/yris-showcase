"""채점 함수 — 층×모드 디스패처·하이브리드 채점·순수성(task 2). 소비자 3곳이 호출.

**하이브리드 채점**: 결정적 검사(harness.checkers) + 좁은 LLM 심판(판단 필요분).
디스패처 2모드 — `per_card`(카드 배치, 콜 예산 = 배치당 1콜)·`whole_view`(뷰당 1콜).

**순수성 = 이 슬라이스의 척추**(빠른 루프 4계약 ①): **부수효과 0·DB 무접근·자동 발행 0**.
채점 함수는 판정만 반환하고, 영속(quality_review)·라우팅(needs-human)·정지 사유 산출은 **호출자
(지휘자) 몫**이다. LLM 호출은 주입된 `llm.client_extract.StructuredExtractionClient` 경계
뒤에서만(아래 「채널」 절 — 테스트는 고정 판정 픽스처).

**파싱 실패 정책**: 전체 실패(파싱 깨짐·유효 판정 0·호출 실패)는 결정적 재호출 K회
후 `parse_failed=True`(무판정 통과 0 — 지휘자가 needs-human+마커, fail-open 금지). 부분 실패
(일부 finding 형태 깨짐)는 그 finding만 스킵(나머지 유지).

**심판 모델 = 상위 추론 티어**: 생성자 주입·코드 기본값 금지(호출자가
`ctx.config.models["scoring"]` 주입).

**채널 = structured output**(`StructuredExtractionClient.complete_structured`): 심판 출력은 JSON
판정이라 형식 강제가 provider 쪽에 있어야 한다. 산문 채널(`complete`)로 두면 프롬프트 문면이 JSON을
요구하지 않는 한(그 원문은 ai/ 레포 소유라 이 레포가 보장할 수 없다) 실 모델이 산문을 돌려주고 K회
재호출이 전량 파싱 실패로 소진된다 — 자문 하네스가 무판정으로 굳는 경로다(스모크 실측).
"""

from __future__ import annotations

import json
from collections.abc import Iterable, Mapping, Sequence
from typing import TYPE_CHECKING, Any

from harness.checkers import (
    ScoringCard,
    apply_abstention,
    parse_cards,
    run_deterministic_checks,
)
from harness.safety import ISSUE_VOCAB, SafetyResult, SafetyUnion, evaluate_safety
from harness.verdict import Decision, Finding, ScoringVerdict
from harness.vocab import DeltaCriterion, Layer, Mode, judge_criteria_for

if TYPE_CHECKING:  # `llm.prompts_harness` → `harness.rubric` → `harness/__init__` 순환 차단.
    # 두 심볼은 주석(annotation)에만 쓰인다 — 런타임 import가 있으면 `import llm.prompts_harness`가
    # 먼저 일어난 프로세스에서 부분 초기화 모듈 참조로 죽는다(import 순서 종속 — 컴포지션 루트 발견).
    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_harness import HarnessPromptStore


class JudgeParseError(ValueError):
    """LLM 심판 출력 파싱 실패(전체 실패 — 무판정). K회 재호출 후 needs-human."""


class HybridScorer:
    """delta층·뷰층 공용 순수 채점 함수(계약). 소비자가 생성·주입, 지휘는 소비자 몫.

    생성 주입: `llm`(경계 — 테스트 fake)·`prompts`(층×모드 스토어)·`model`(상위 추론 티어,
    코드 기본값 금지)·`safety`(중앙 union 소비 — 선택, 미주입 시 안전 검사 스킵)·`retry_k`(파싱
    실패 재호출 상한). 채점 함수 자체는 순수 — 이 인스턴스는 상태를 영속하지 않는다(4계약 ①).
    """

    def __init__(
        self,
        *,
        llm: StructuredExtractionClient,
        prompts: HarnessPromptStore,
        model: str,
        safety: SafetyUnion | None = None,
        retry_k: int = 2,
    ) -> None:
        self._llm = llm
        self._prompts = prompts
        self._model = model
        self._safety = safety
        self._retry_k = retry_k
        # 직전 심판 시도들의 실패 사유(종류만). 무판정 판정에 실려 지휘자·검수 화면까지 간다 —
        # 「왜 판정이 없는가」가 기록에 남지 않으면 전송 실패와 형식 위반이 같은 얼굴을 한다.
        self._last_failures: list[str] = []

    def score(
        self, *, layer: str, mode: str, target: Mapping[str, Any], context: Mapping[str, Any]
    ) -> ScoringVerdict:
        """층(delta|view)·모드(per_card|whole_view)·대상·컨텍스트(fresh-only) → 구조화 판정.

        컨텍스트 관용 키: `anime_id`·`boundary_n`(안전 검사 재료 — 4계약 ③·이름 union) ·
        `source_index`(소스-부재 필터, {line:text}) · `evidence_lines`(근거-부재 필터, 유효 인용 라인) ·
        `rendered_input`(선택 — fresh-only 프롬프트 입력, 미주입 시 카드에서 구성).
        """
        layer_e = Layer(layer)
        mode_e = Mode(mode)
        ctx = dict(context or {})
        cards = parse_cards(layer_e, mode_e, target)

        # 1) 결정적 검사(LLM 무관여 — 이미 층 화이트리스트 안).
        det_findings = run_deterministic_checks(layer_e, cards)

        # 2) 안전 검사(중앙 union 소비의 결정적 검사 — 편집 품질과 별개 축). 사유는 finding으로도
        #    싣는다 — 안전 정지는 심판 없이 끝나므로 이것이 없으면 「무엇 때문인가」가 기록에 없다.
        safety = self.safety_result(cards, ctx)
        unsafe = safety is not None and not safety.safe
        if unsafe:
            det_findings = [*det_findings, *_safety_findings(safety)]

        # 3) 좁은 LLM 심판(배치/뷰 = 1콜, 파싱 실패 K회 재호출).
        rendered = self._render_input(cards, ctx)
        if not rendered.strip():
            # **빈 입력으로는 심판을 부르지 않는다**. 판정할 것이 없어서만이 아니라, 빈 user 메시지는
            # provider가 요청 자체를 거부하기 때문이다(실측 400). 그 거부는 호출 실패로 접히고
            # 재호출 예산을 그대로 소진하므로, 빈 뷰 하나가 심판 콜 세 번과 무판정을 만든다.
            # 판정 없음은 통과가 아니다(fail-open 금지) — 결정적 검사분만 들고 무판정으로 남긴다.
            return ScoringVerdict(
                decision=Decision.FAIL,
                confidence=0.0,
                findings=tuple(det_findings),
                unsafe=unsafe,
                parse_failed=True,
                judge_failures=("skip:empty_input",),
            )
        # 섹션 어휘는 컨텍스트가 실어 온다(호출자가 블록을 안다) — 심판이 지적을 어느 자리에 걸지
        # 목록에서 고르게 하는 축이다. 없으면 종전대로 열지 않는다(대상 필드만).
        sections = ctx.get("sections") or ()
        prompt = self._prompts.render(
            layer_e, mode_e, rendered_input=rendered, context=ctx,
            sections=tuple(str(x) for x in sections),
            # 대상 언어 — 없으면 심판이 영어 뷰를 보고 「번역이 안 됐다」를 지적한다(실측).
            lang=str(ctx.get("lang") or ""),
        )
        judged = self._judge(prompt.system, prompt.user, prompt.schema)
        if judged is None:
            # 전체 파싱 실패 = 무판정. 통과 0(fail-open 금지) — 지휘자가 needs-human+마커.
            return ScoringVerdict(
                decision=Decision.FAIL,
                confidence=0.0,
                findings=tuple(det_findings),
                unsafe=unsafe,
                parse_failed=True,
                judge_failures=tuple(self._last_failures),
            )
        confidence, judge_findings = judged

        # 4) 기권 필터(범위 밖 criterion·소스-부재·근거-부재 — LLM 산출분에만).
        # 심판에는 **judge criterion만** 허용(결정적 criterion 참칭 finding 드롭 — 워밍업 라우팅이
        # criterion 이름으로 결정적/심판을 가르므로 이 분리가 계약을 코드로 강제).
        judge_findings = apply_abstention(
            layer_e,
            judge_findings,
            source_index=ctx.get("source_index"),
            evidence_lines=_as_frozen_int(ctx.get("evidence_lines")),
            allowed_criteria=judge_criteria_for(layer_e),
        )

        all_findings = tuple(det_findings) + tuple(judge_findings)
        decision = Decision.PASS if not all_findings else Decision.FAIL
        return ScoringVerdict(
            decision=decision,
            confidence=confidence,
            findings=all_findings,
            unsafe=unsafe,
            parse_failed=False,
        )

    # ── 내부 ──────────────────────────────────────────────────────────
    def safety_result(
        self, cards: Sequence[ScoringCard], ctx: Mapping[str, Any]
    ) -> SafetyResult | None:
        """안전 검사(중앙 union) — 재료(union·anime_id·boundary_n) 주입 시에만 평가, 아니면 None.

        미주입 시 None(지휘자가 재료를 준 축만 강제 — extract는 별도 safety_check 콜러블 사용).
        공개 표면인 이유: 안전 사유로 멈춘 후보를 **심판 없이** 다시 판정하는 자리(enrich 재판정)가
        같은 함수를 써야 채점과 재판정이 갈리지 않는다.
        """
        if self._safety is None:
            return None
        anime_id = ctx.get("anime_id")
        boundary_n = ctx.get("boundary_n")
        if not isinstance(anime_id, int) or not isinstance(boundary_n, int):
            return None
        return evaluate_safety(cards, anime_id=anime_id, boundary_n=boundary_n, union=self._safety)

    def _judge(
        self, system: str, user: str, schema: Mapping[str, Any]
    ) -> tuple[float, list[Finding]] | None:
        """LLM 심판 호출 + 파싱(전체 실패 시 결정적 재호출 K회). None = 전체 실패.

        전체 실패 3종을 모두 재호출로 흡수한다: 파싱 깨짐·유효 판정 0(JudgeParseError) +
        **호출 실패 잔여**(호출 예외 — 타임아웃·API 오류). 호출을 try 밖에 두면 첫 예외가
        무재시도로 전파돼 자문 하네스가 게시 작업을 죽인다(적대 검토 confirmed — fail-open 금지).

        `schema`는 렌더 산출이 실어 온 층별 responseSchema다 — 재호출도 같은 강제를 탄다(형식이
        프롬프트 운에 좌우되면 K회 재호출이 같은 산문을 K번 받는다).
        """
        self._last_failures = []
        for _ in range(self._retry_k + 1):  # 1 초기 + K 재호출.
            try:
                raw = self._llm.complete_structured(
                    model=self._model,
                    system=system,
                    user=user,
                    schema=schema,
                    purpose="harness:judge",
                )
                return _parse_judge(raw)
            except JudgeParseError as exc:
                self._last_failures.append(f"parse:{exc}")
            except Exception as exc:  # LLM 호출 실패를 결정적 재호출로 흡수("호출 실패 잔여").
                # **사유를 남긴다**(종류만 — 메시지엔 응답 본문이 섞여 나올 수 있다). 종전엔 통째로
                # 삼켜서 무판정의 이유가 어디에도 안 남았고, 「수리했는데 진전이 없다」만 보였다.
                # 실측에서 심판 콜의 40%가 전송 실패였는데(응답 지연 → 서버 연결 종료) 그 사실이
                # 판정 기록에 없어 원인을 사후에 말할 수 없었다.
                self._last_failures.append(f"call:{type(exc).__name__}")
        return None

    def _render_input(self, cards: Sequence[ScoringCard], ctx: Mapping[str, Any]) -> str:
        """fresh-only 프롬프트 입력 구성(자기 회차 카드만 — 원문 유입 금지).

        `ctx["rendered_input"]`이 있으면 그대로(지휘자가 fresh-only 렌더 구성), 없으면 카드 요지로.
        """
        pre = ctx.get("rendered_input")
        if isinstance(pre, str):
            return pre
        return "\n".join(f"[{c.key}] {c.content}" for c in cards)


def _parse_judge(raw: str) -> tuple[float, list[Finding]]:
    """심판 JSON 파싱 — {confidence, findings[]}. 전체 실패는 JudgeParseError(무판정)."""
    try:
        data = json.loads(raw)
    except (json.JSONDecodeError, TypeError) as exc:
        raise JudgeParseError("JSON 파싱 실패") from exc
    if not isinstance(data, dict) or "confidence" not in data:
        raise JudgeParseError("유효 판정 0(confidence 결손)")
    try:
        confidence = max(0.0, min(1.0, float(data["confidence"])))
    except (TypeError, ValueError) as exc:
        raise JudgeParseError("confidence 비수치") from exc
    raw_findings = data.get("findings", [])
    if not isinstance(raw_findings, list):
        raise JudgeParseError("findings 비배열")
    findings: list[Finding] = []
    for rf in raw_findings:
        if not isinstance(rf, Mapping) or "criterion" not in rf:
            continue  # 부분 실패 — 형태 깨진 finding만 스킵(나머지 유지).
        findings.append(
            Finding(
                criterion=str(rf["criterion"]),
                section=str(rf.get("section", "")),
                target=str(rf.get("target", "")),
                reason=str(rf.get("reason", "")),
                evidence_line=_opt_int(rf.get("evidence_line")),
                repair_note=str(rf.get("repair_note", "")),
            )
        )
    return confidence, findings


def _opt_int(value: Any) -> int | None:
    if value is None:
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _as_frozen_int(value: Iterable[int] | None) -> frozenset[int] | None:
    if value is None:
        return None
    return frozenset(int(v) for v in value)


def _safety_findings(safety: SafetyResult) -> list[Finding]:
    """안전 사유 → 결정적 finding. 참조·회차 사유는 자기완결성(미해소 참조), 어휘 사유는 닫힌 어휘.

    target이 참조 id인 이유가 이 함수의 전부다 — 검수 화면은 finding의 대상을 그대로 보여 주므로,
    안전 정지 후보에서 「어느 참조가 미등재인지」를 여기서 처음 말할 수 있다(종전 문면: 「어느 참조가
    미등재인지는 이 탭이 말하지 못합니다」).
    """
    return [
        Finding(
            criterion=(
                DeltaCriterion.CLOSED_VOCAB.value
                if kind == ISSUE_VOCAB
                else DeltaCriterion.SELF_CONTAINMENT.value
            ),
            target=target,
            reason=f"안전 검사 — {detail}",
        )
        for kind, target, detail in safety.issues
    ]
