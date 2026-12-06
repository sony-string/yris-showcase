"""뷰층 하네스 교대 호출 지휘 — 심판↔자기 도구(localize·블록요약) 교대(2b 확정).

하네스 슬라이스는 **순수 채점 함수 + 계약**만 제공(범위 밖). materialize가 게시 전 **심판↔자기 도구 교대
호출**을 지휘한다: 심판 fail → 자기 도구(localize 번역기·블록요약 compaction) 재수리 → 재심판.
재시도 상한 **K_view = 잡 설정**(기본 보수). **정지 어휘 = 뷰층 3종 `pass`·`k_reached`·
`no_progress`**(안전 2종 rejected_unsafe·round0_unsafe는 뷰층 발화 불가 — 편집 품질만, 안전은 게이트
권위). 상한 도달·정체 = **needs-human 신호**(signal_harness 성분). 판정 영속은 이 슬라이스(기록 헬퍼
소유).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from observability.trace import set_current_loop_round
from orchestration.hashing import input_hash

if TYPE_CHECKING:
    from collections.abc import Mapping

    from pipeline.materialize.ports import ViewJudge, ViewRepair

# 뷰층 정지 어휘 5종(2b 확정 3종 + 무판정 + 수리 불가). 안전 2종은 뷰층에서 발화 불가(계약 위반).
# 무판정(`judge_unavailable`)이 따로 서는 이유는 앞의 셋과 **원인의 종류가 다르기** 때문이다 —
# 셋은 「뷰를 보고 이런 판단을 했다」이고 이것은 「보지 못했다」다. 종전에는 이 상태가 빈 지적으로
# 접혀 `no_progress`로 기록됐고, 그러면 검수 기록만 보고는 인프라 장애를 내용 문제로 읽는다.
# 수리 불가(`unrepairable`)도 같은 이유로 따로 선다 — 「고쳤는데 안 줄었다」(no_progress)와
# 「수리 도구가 원리적으로 못 받는다」는 처방이 다르고, 후자는 값으로 서야 질의·경보가 걸린다.
STOP_PASS = "pass"
STOP_K_REACHED = "k_reached"
STOP_NO_PROGRESS = "no_progress"
STOP_JUDGE_UNAVAILABLE = "judge_unavailable"
STOP_UNREPAIRABLE = "unrepairable"
VIEW_STOP_REASONS: frozenset[str] = frozenset(
    {STOP_PASS, STOP_K_REACHED, STOP_NO_PROGRESS, STOP_JUDGE_UNAVAILABLE, STOP_UNREPAIRABLE}
)

# 심판이 **실제로 뷰를 보고 내린** 정지 4종 — 하네스 승계 자격의 어휘. 무판정을 빼는 이유는
# 물려줄 판단 자체가 없기 때문이다: 승계를 열면 인프라 장애 신호가 프로즈 불변 재물질화를
# 관통해 영속된다(실측 — 쿼터 사고 구간의 무판정 신호가 이튿날 성공 잡 산출 전량에 판정
# 기록 없이 물려졌다). 수리 불가는 심판이 실제로 보고 내린 판정이라 승계 자격이 있다 —
# 프로즈가 같으면 같은 지적이 같은 이유로 수리 불가일 것이므로 재채점은 같은 결론에 비용만 낸다.
JUDGED_VIEW_STOP_REASONS: frozenset[str] = frozenset(
    {STOP_PASS, STOP_K_REACHED, STOP_NO_PROGRESS, STOP_UNREPAIRABLE}
)

# 뷰층에서 금지된 안전 정지 어휘(delta층 전용 — 발화 시 계약 위반).
_FORBIDDEN_VIEW_REASONS: frozenset[str] = frozenset({"rejected_unsafe", "round0_unsafe"})


@dataclass(frozen=True)
class ViewFinding:
    """뷰층 finding — 닫힌 criterion·대상 지점·사유·근거·수리 지향 지적."""

    criterion: str  # 요약 충실성·번역 품질·조립 일관성(닫힌 enum)
    target: str  # 문제가 된 실제 문자열(사람이 읽는 근거)
    reason: str = ""
    evidence: str = ""
    repair_hint: str = ""
    # 지적이 걸린 뷰 섹션 — **수리가 고칠 자리를 찾는 축**. 대상 문자열과 갈라 둔다(실측: 하나로
    # 두면 심판이 본문 조각을 넣고 수리는 그 값을 섹션 키로 조회해 아무것도 못 찾는다).
    section: str = ""

    @property
    def logical_key(self) -> tuple[str, str]:
        """정체 비교 키 = criterion × **섹션**(재생성 라운드 관통).

        섹션으로 비교하는 이유는 대상 문자열이 라운드마다 바뀌기 때문이다 — 수리가 문장을 고치면
        같은 자리의 같은 지적이라도 문자열이 달라져 매번 새 지적으로 보인다. 그러면 지적이 실제로
        줄어도 비교가 성립하지 않는다. 섹션이 없으면 종전대로 대상 문자열로 접는다.
        """
        return (self.criterion, self.section or self.target)


@dataclass(frozen=True)
class ViewJudgment:
    """뷰층 심판 판정(구조화 판정) — pass|fail + 신뢰도 + findings."""

    verdict: str  # pass | fail (안전 2종 발화 불가 — 뷰층)
    confidence: float = 0.0
    findings: tuple[ViewFinding, ...] = ()
    # 심판이 **뷰를 보지 못했다**(재호출 상한까지 호출·파싱 전부 실패). 불합격인 것은 같지만 이유의
    # 종류가 다르다 — 지적이 비어 있는 것이 정상이고, 재수리로 나아질 수 있는 상태가 아니다.
    judge_unavailable: bool = False
    judge_failures: tuple[str, ...] = ()

    def finding_keys(self) -> frozenset[tuple[str, str]]:
        return frozenset(f.logical_key for f in self.findings)


@dataclass(frozen=True)
class HarnessResult:
    """뷰층 하네스 루프 산출 — 최종 뷰 + 정지 사유 + needs-human(signal_harness 성분)."""

    view: Mapping
    stop_reason: str
    needs_human: bool
    rounds: int
    final_judgment: ViewJudgment | None = None
    review_log: tuple[ViewJudgment, ...] = field(default_factory=tuple)
    # 무판정 정지의 시도별 실패 종류 — 그 정지에서 지적은 정상적으로 비므로 「왜 판정이 없나」를
    # 말할 수 있는 값이 이것뿐이다(판정 기록의 사유 문구 재료).
    judge_failures: tuple[str, ...] = ()
    # 최종 판정의 **라우팅 가능 지적 수가 라운드 0보다 적은가** — 「깨끗하진 않지만 나아졌다」의 축.
    # 지휘자의 채택 판정이 이 값을 읽는다: 정체·상한으로 끝나도 지적이 줄었으면 그 판이 원본보다
    # 낫다(심판 자신의 기준으로). 안전 반려(마스킹 되살아남·본문 소실·스키마)는 라운드 안에서
    # 이미 걸러지므로, 여기까지 온 산출은 그 축들을 통과한 것이다.
    improved: bool = False


def run_view_harness(
    view: dict,
    *,
    judge: ViewJudge,
    repair: ViewRepair,
    k_view: int,
    context: dict | None = None,
) -> HarnessResult:
    """뷰층 심판↔자기 도구 교대 루프. 정지 = pass|k_reached|no_progress|unrepairable. 상한·정체·
    수리 불가 = needs-human.

    `whole_view`는 뷰당 1콜(라운드마다 1). K_view = 재수리 상한(잡 설정). no_progress = 직전 라운드
    finding 집합이 부분집합으로도 감소하지 않을 때 조기 정지 — 판정 모수는 **라우팅 가능한 지적**
    뿐이다(수리 도구가 못 받는다고 판명된 키는 진행·정체 어느 쪽으로도 세지 않는다). 잔여 지적이
    전부 수리 불가면 `unrepairable`로 종결한다 — 못 고치는 지적 하나가 그 라운드에 성공한 다른
    수리까지 폐기시키던 자리를 닫는 정지다(채택 여부는 지휘자 몫).
    """
    context = context or {}
    log: list[ViewJudgment] = []
    prev_findings: tuple | None = None
    baseline: tuple | None = None
    current = view

    try:
        for attempt in range(k_view + 1):  # attempt 0 = 원본 심판, 1..K_view = 재수리 후 심판.
            # 라운드 좌표(관측 채널) — 이 라운드의 심판·재수리 콜이 트레이스에서 r{n}으로 묶인다.
            set_current_loop_round(attempt)
            judgment = judge.judge_view(current, context=_round_context(context, current))
            _guard_view_verdict(judgment)
            log.append(judgment)

            if judgment.judge_unavailable:
                # 심판이 뷰를 보지 못했다 — **즉시 정지**. 지적이 없는데 재수리를 돌리는 것은 뜻이
                # 없고(고칠 대상이 없다), 심판이 죽는 흔한 원인이 호출 실패라 라운드를 더 도는 것은
                # 같은 실패를 재시도 사다리째 한 벌 더 태우는 일이다. needs-human은 참이다 —
                # 이 뷰는 품질이 나쁜 것이 아니라 **검수를 받지 못한** 상태다.
                return _result(
                    current, STOP_JUDGE_UNAVAILABLE, needs_human=True, rounds=attempt,
                    judgment=judgment, log=log, judge_failures=judgment.judge_failures,
                )

            if judgment.verdict == STOP_PASS:
                return _result(
                    current, STOP_PASS, needs_human=False, rounds=attempt, judgment=judgment, log=log
                )

            # 수리 도구가 「원리적으로 못 받는다」고 판명한 지적 키 — 재수리 콜백(도구)이 직전
            # 수리 라운드의 산출로 세운다(누적 아님 — 도구 쪽 규율). 진행·정체 판정의 모수에서
            # 빼고, 잔여가 이것뿐이면 수리 불가 종결이다.
            unroutable = _unroutable_of(repair)
            keys = judgment.finding_keys()
            routable = keys - unroutable
            if keys and unroutable and not routable:
                # 남은 지적 전부가 도구 없는 지적 — 라운드를 더 돌면 같은 지적으로 정체만 확정된다.
                # 사람 몫으로 남기고 종결한다(needs-human — 성공한 수리의 채택은 지휘자가 허용).
                # `keys` 가드가 없으면 지적 0건짜리 fail(현 어댑터로는 도달 불가 — 방어)이 「잔여
                # 전부 수리 불가」로 위장돼 근거 없는 채택이 열린다.
                return _result(
                    current, STOP_UNREPAIRABLE, needs_human=True, rounds=attempt,
                    judgment=judgment, log=log,
                )
            # 진행·정체 판정 모수는 **이번 라운드의 수리 불가 키를 소급 제외한** 지적이다 — 도구가
            # 못 받는다고 판명한 키는 직전 판정에서도 빼야 그 키가 영원히 남아 「고칠 수 있는 지적이
            # 실제로 줄고 있는」 라운드까지 정체로 읽히지 않는다.
            def _routable(findings, *, skip=unroutable):
                return tuple(f for f in findings if f.logical_key not in skip)

            cur = _routable(judgment.findings)
            if baseline is None:
                baseline = judgment.findings
            prev = None if prev_findings is None else _routable(prev_findings)
            if prev:
                prev_keys = frozenset(f.logical_key for f in prev)
                cur_keys = frozenset(f.logical_key for f in cur)
                # 진행은 두 축 중 하나면 성립한다.
                #   ① 직전 지적 중 **하나라도 사라졌다**(키 축) — 하나를 고치면 그 자리에 다른
                #      지적이 새로 보이는 것이 수리의 정상 모습이라, 지적이 바뀌기만 해도 정체로
                #      읽으면 나아지는 라운드가 첫 번째에서 끊긴다.
                #   ② **총 건수가 줄었다**(건수 축) — 키가 (criterion × 섹션)이라 성겨서, 같은
                #      섹션에 같은 종류 지적이 하나라도 남으면 ①이 안 잡힌다. 실측: 지적이
                #      3건→2건→1건으로 줄고 있는데 1라운드에서 끊겨 개선된 수리본이 폐기됐다
                #      (live7 인물 관계도 1화 2건→1건).
                # 모수가 **비면 판정을 건너뛴다** — 직전 지적이 전부 수리 불가였던 라운드에서 새로
                # 뜬 지적을 시도도 없이 폐기하지 않는다.
                if not (cur_keys & prev_keys < prev_keys or len(cur) < len(prev)):
                    return _result(
                        current, STOP_NO_PROGRESS, needs_human=True, rounds=attempt,
                        judgment=judgment, log=log,
                        improved=len(cur) < len(_routable(baseline)),
                    )
            prev_findings = judgment.findings

            if attempt >= k_view:  # 재수리 상한 소진(K_view) — 불합격 유지.
                return _result(
                    current, STOP_K_REACHED, needs_human=True, rounds=attempt, judgment=judgment,
                    log=log,
                    improved=len(_routable(judgment.findings)) < len(_routable(baseline or ())),
                )

            repaired = repair(current, judgment)  # 자기 도구(localize·compaction) 재수리 → 재심판.
            if repaired == current:
                # 수리가 판을 한 글자도 못 바꿨다 — 같은 판을 다시 채점하면 돈만 들고, 판정이 흔들려
                # 통과가 나오면 고친 것 없는 판이 합격으로 게시된다(실측: 진격거 2라운드의 약 25%가
                # 바이트 동일한 판이었고 그중 일부가 그대로 통과했다). 사람에게 보내되, 도구가 이번
                # 지적을 전부 못 받는다고 판명했으면 그 판명대로 수리 불가로 닫는다(다음 라운드가
                # 같은 판을 보고 내렸을 결론이다). 라운드 수는 **시도한 수리 수**다(판이 안 바뀐 수리도
                # 시도다).
                unroutable_now = _unroutable_of(repair)
                if keys and keys <= unroutable_now:
                    return _result(
                        current, STOP_UNREPAIRABLE, needs_human=True, rounds=attempt + 1,
                        judgment=judgment, log=log,
                    )
                # 「나아졌나」도 다음 라운드가 같은 판을 보고 셀 기준(방금 수리가 판명한 수리 불가 키)으로
                # 센다.
                return _result(
                    current, STOP_NO_PROGRESS, needs_human=True, rounds=attempt + 1,
                    judgment=judgment, log=log,
                    improved=len(_routable(judgment.findings, skip=unroutable_now))
                    < len(_routable(baseline or (), skip=unroutable_now)),
                )
            current = repaired
    finally:
        set_current_loop_round(None)  # 루프 밖 콜(후속 조립)이 라운드 좌표를 상속하지 않게.

    # 도달 불가(루프가 항상 return) — 방어.
    return _result(current, STOP_K_REACHED, needs_human=True, rounds=k_view, judgment=None, log=log)


def _round_context(context: dict, view: Mapping) -> dict:
    """이 라운드 심판에게 줄 맥락 — `glossary_for`가 있으면 **지금 판**으로 확정 표기 목록을 다시 고른다.

    목록이 뷰가 부르는 행으로 좁혀진 뒤로는 라운드 0 판으로 고른 목록을 끝까지 쓰면 안 된다 — 수리가
    지적대로 새 표기를 들인 판을 다음 라운드 심판이 그 행 없이 보면, 번역기가 따른 표기를 심판이 위반으로
    잡는 어긋남이 되살아난다.
    """
    glossary_for = context.get("glossary_for")
    if glossary_for is None:
        return context
    return {**{k: v for k, v in context.items() if k != "glossary_for"}, "glossary": glossary_for(view)}


def _unroutable_of(repair: object) -> frozenset[tuple[str, str]]:
    """재수리 콜백의 라우팅 불가 키 표면 — 없거나 형이 어긋나면 빈 집합(기능 후퇴, 크래시 금지).

    이 하네스는 fail-open 차단을 위해 심판 예외를 흡수하는 층이다 — 선택 표면의 형 오류가 루프를
    뚫고 나가 게시 노드를 죽이면 안 된다. 문자열 등 키 공간 밖 원소는 어차피 논리 키와 매치되지
    않아 빼기 연산에서 무해하다.
    """
    raw = getattr(repair, "unroutable_keys", None)
    if raw is None:
        return frozenset()
    try:
        return frozenset(raw)
    except TypeError:
        return frozenset()


def _guard_view_verdict(judgment: ViewJudgment) -> None:
    """뷰층 판정은 pass|fail만 — 안전 정지 어휘 발화 = 계약 위반."""
    if judgment.verdict in _FORBIDDEN_VIEW_REASONS:
        msg = f"뷰층 심판이 안전 정지 어휘 발화(계약 위반 — 편집 품질만): {judgment.verdict}"
        raise ValueError(msg)


def _result(
    view, stop_reason, *, needs_human, rounds, judgment, log, judge_failures=(), improved=False
) -> HarnessResult:
    return HarnessResult(
        view=view,
        stop_reason=stop_reason,
        needs_human=needs_human,
        rounds=rounds,
        final_judgment=judgment,
        review_log=tuple(log),
        judge_failures=tuple(judge_failures),
        improved=improved,
    )


# 프로젝션이 gate② **뒤에** 심는 문자열 필드 — 데이터-only 성분(`projection_inputs`)의 산출이다. 심판·의미
# 누수 자문의 입력과 심판 입력 지문 모두에서 뺀다. 작품 표시명·회차명은 TMDB에서 수집한 값이고 TMDB 약관이
# AI 입력 사용을 금지한다(표시 전용). 곡 링크는 YouTube·Spotify 응답에서 온 식별자다. 셋 다 편집 품질 판정의
# 대상도 아니라, 지문에 담으면 그 교정 하나가 그 블록 뷰 전량의 재채점을 부른다(데이터-only 변경은 LLM 단계를
# 재발화하지 않는다는 보장).
PROJECTED_TOP_FIELDS: frozenset[str] = frozenset({"animeTitle", "epTitle"})
PROJECTED_ITEM_FIELDS: dict[str, frozenset[str]] = {
    "music": frozenset({"youtubeLink", "spotifyLink"}),
}


def judge_view_body(view: Mapping[str, Any]) -> dict[str, Any]:
    """심판에 싣는 뷰 본문 — 프로젝션이 심는 데이터-only 문자열을 뺀 값(프롬프트와 입력 지문이 같은 값)."""
    body: dict[str, Any] = {}
    for key, value in view.items():
        if key in PROJECTED_TOP_FIELDS:
            continue
        dropped = PROJECTED_ITEM_FIELDS.get(key)
        body[key] = (
            [
                {k: v for k, v in item.items() if k not in dropped} if isinstance(item, dict) else item
                for item in value
            ]
            if dropped and isinstance(value, list)
            else value
        )
    return body


def has_prose_leaf(value: Any) -> bool:
    """값에 문자열 리프가 하나라도 있는가(= 편집 품질 심판의 대상인가). 결정적."""
    if isinstance(value, str):
        return True
    if isinstance(value, dict):
        return any(has_prose_leaf(v) for v in value.values())
    if isinstance(value, (list, tuple)):
        return any(has_prose_leaf(v) for v in value)
    return False


def view_has_judge_input(view: Mapping[str, Any]) -> bool:
    """뷰에 심판이 읽을 프로즈가 있는가 — 없으면 판정 대상 자체가 없다.

    「판정 없음은 통과가 아니다」는 심판이 **볼 것을 못 본** 경우(호출·파싱 실패)의 규율이다. 볼 것이
    없는 뷰(사용자 게이트가 행을 전부 비운 능력표처럼 구조만 남은 뷰)까지 그 규율로 다루면 채점기가
    빈 입력을 무판정으로 돌려주고, 그 무판정이 검수 신호가 되어 빈 표마다 사람이 불려 나온다(실측:
    1화 능력표 EN·KO에 「품질 지적」 배지, 지적 0건). 판정할 프로즈의 유무는 채점기의 빈 입력 판정과
    같은 술어(문자열 리프)로 본다 — 빈 문자열 필드는 프로즈다(내용의 부재는 지적 대상이다). 프로젝션이
    심는 필드는 심판에 실리지 않으므로 빼고 본다(작품명·회차명만 남은 뷰를 세우면 빈 입력 무판정이 된다).
    """
    return any(has_prose_leaf(value) for value in judge_view_body(view).values())


def judge_input_digest(
    view: Mapping[str, Any],
    *,
    context: Mapping[str, Any],
    rubric: str,
    model: str,
    generation: int = 1,
) -> str:
    """**심판 입력 지문** — 심판이 실제로 보는 것의 지문(재채점 여부의 판단 축).

    담는 것: 판정할 프로즈 절(문자열 리프가 있는 최상단 절 — 채점기가 카드로 만드는 것과 같은 술어) ·
    절 목록 · 언어 · 심판에게 준 확정 표기 목록 · 원문(번역 뷰) · 루브릭 버전 · 심판 모델 · 루브릭 산출
    세대. 같으면 심판이 같은 입력을 다시 받는 것이라 직전 판정을 물려받는다. 세대가 드는 이유는 지문 밖의
    판정 변경(심판 코드·스키마·통과 임계)을 세대 상향으로 반영하기 위해서다 — 세대를 올리면 다시 채점한다.

    입력 해시를 멱등 키로 쓰던 시절에는 번역 정체성·압축 카드 버전·계약 버전처럼 심판이 보지 않는 값이
    바뀌어도 재채점이 돌았다 — 본문이 한 글자도 안 바뀐 뷰에 상위 추론 티어를 다시 태우는 비용이다.
    반대로 루브릭·모델을 지문에 담아, 그 둘이 바뀌면 다시 조립되는 뷰는 옛 판정을 물려받지 않는다.

    `context`의 호출 가능 값(라운드별 재선별 함수)은 입력이 아니라 도구라 담지 않는다.
    """
    body = {str(key): value for key, value in view.items() if has_prose_leaf(value)}
    glossary = context.get("glossary") or {}
    return input_hash(
        {
            "view": body,
            "sections": [str(section) for section in context.get("sections") or ()],
            "lang": str(context.get("lang") or ""),
            "glossary": sorted((str(k), str(v)) for k, v in dict(glossary).items()),
            "source": context.get("source"),
            "rubric": rubric,
            "model": model,
            "rubric_generation": generation,
        }
    )
