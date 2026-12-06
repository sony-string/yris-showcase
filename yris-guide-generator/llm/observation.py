"""LLM 호출 관측 레코드 — **관측 반출 단일 지점**(NFR-5 마스킹의 코드 자리).

`llm/client.py` 계약 문면이 "원문 마스킹/해시는 이 경계의 관측 반출 단일 지점에서 강제한다 —
어댑터·프롬프트 조립부가 아니라 여기"라고 못 박은 그 지점이다. 클라이언트는 호출마다
`build_call_record`로 레코드를 만들어 sink로 넘긴다.

반출은 **콜별 차등**이다: C-2가 금지하는 것은 자막·원작 원문의 관측 로그 경유 저장이지
모든 프롬프트가 아니다. 자막 원문이 실릴 수 있는 콜 계열만 본문을 싣지 않고(길이·콘텐츠 해시만),
그 외 콜(수집 위키 산문 입력·파생 프로즈 입력)은 프롬프트·응답 본문을 관측에 내보낸다 — 입출력
실물이 안 보이면 운영 진단이 인프로세스 재현으로 후퇴한다(3화 스모크 실측).

마스킹은 **레코드 생산 지점에서** 강제된다: 자막 계열 콜의 레코드에는 본문이 애초에 탑재되지
않으므로(빈 문자열), sink 구현이 무엇을 하든 원문이 샐 수 없다. 등재되지 않은 purpose는
마스킹된다(fail-closed) — 새 콜 계열의 본문 반출은 표 등재가 곧 결정이다.

전문 반출 콜 안에도 원문 구간이 섞일 수 있다(보강 콜 = 보강 지시 + 자막 블록). 그 경우는 콜 계열을
통째로 막는 대신 **그 구간만 가린다**: 자막 블록을 아는 조립 지점이 구간을 표시하고, 레코드 생산이
관측 사본에서만 그 문자열을 진단 표시로 바꾼다. 표시는 정확 일치 대조라 관측 층이 원문 모양을 추측하지
않는다(패턴 매칭은 오누락이 곧 유출이다). 실제로 발신되는 프롬프트·해시·길이는 원본 그대로다.

sink 구현은 관측 백엔드 몫이다(`observability.langfuse` 등). sink 예외는 호출을 죽이지 않는다 —
관측 실패로 파이프라인이 서는 것이 더 나쁘다(대신 그 사실 자체는 마커로 드러난다).
"""

from __future__ import annotations

import threading
from contextlib import contextmanager
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Protocol, runtime_checkable

from observability.trace import current_loop_round, current_unit
from orchestration.hashing import input_hash

if TYPE_CHECKING:
    from collections.abc import Iterator

# 호출 용도(잡 설정의 모델 배정 role과 같은 어휘 + 임베딩). 집계·비용 배분 축이다.
ROLE_GENERATION = "generation"
ROLE_SCORING = "scoring"
ROLE_SUBTITLE_DERIVE = "subtitle_derive"
ROLE_EMBEDDING = "embedding"

# ── 본문 반출 정책 ────────────────────────────────────────────
# 자막 원문이 프롬프트에 실리는 콜 계열 — 본문 미탑재(자막 원문의 관측 저장 금지). 응답도 함께
# 막는다: 모델이 원문을 되풀이하는 경로를 열지 않는다(fail-safe). 이 계열은 derive와 자막 줄거리
# 세 콜(줄거리·재작성·문장 검증 — 셋 다 렌더한 자막 줄을 싣는다)이다. 줄거리 응답은 파생 서술이지만
# 같은 원칙으로 막는다 — 진단은 저장된 문장 행으로 한다. 미등재여도 마스킹되지만(fail-closed) 결정을
# 표에 남긴다. 채점(subtitle:score)은 원문이 아니라 파생 사실·살균 프로즈·delta 요지의 조립이라 여기
# 안 든다(접두가 겹치지 않는다 — `subtitle:s`까지만 같다).
_MASKED_PURPOSE_PREFIXES: tuple[str, ...] = ("subtitle:derive", "subtitle:synopsis")

# 본문 반출이 확인된 콜 계열 — 입력이 저장 허용 소스(수집 위키 산문)거나 자체 파생물(delta 프로즈·
# 뷰 프로즈·표기 후보)이다. enrich의 자막 근거는 derive가 의역한 파생 사실(subtitle_fact)이지
# 원문이 아니다(원문 비저장 설계의 전제 그대로).
# subtitle:score를 여기 등재한 근거: 프롬프트 성분 전량이 이미 DB에 영속된 값(파생 사실 content·
# 살균 위키 줄·delta 요지)의 조립이고 응답도 플래그·번호·delta 발췌뿐이다 — 같은 union을 쓰는
# 후보 채점(enrich:score)은 처음부터 전문 반출이었다. 접두 하나로 derive와 묶여 있던 동안 검역
# 판정 전문이 관측에 안 남아, 게시를 막은 판정을 사후 검증할 수 없었다(실측 — 전방 누출 오지적
# 의심 건에서 심판이 무근거라 짚은 문장을 어디서도 볼 수 없었다). 같은 접두의 환각 재확인
# (subtitle:score-recheck)도 저장된 줄거리 문장·파생 사실·delta 요지의 조립이라 같은 판단이다.
_FULL_EXPORT_PURPOSE_PREFIXES: tuple[str, ...] = (
    "extract:",
    "enrich:",
    "glossary:",
    "materialize:",
    "harness:",
    "subtitle:score",
    "summary:",
)


def body_export_allowed(purpose: str) -> bool:
    """이 콜의 프롬프트·응답 본문을 관측에 내보내도 되는가(차등 반출 판정).

    등재된 전문 반출 계열만 True. 자막 원문 계열(derive)·미등재 purpose·빈 purpose는 전부
    False(fail-closed) —
    판정 축이 purpose 하나이므로, 콜 계열을 새로 만들면 이 표에 등재해야 본문이 나간다.
    """
    if not purpose or purpose.startswith(_MASKED_PURPOSE_PREFIXES):
        return False
    return purpose.startswith(_FULL_EXPORT_PURPOSE_PREFIXES)


# ── provider 실패 설명 ─────────────────────────────────────────
# 설명 길이 상한. 스키마 검증 실패는 요청 스키마를 통째로 되읊어 오기도 해서, 자르지 않으면
# 진단 한 줄이 관측 레코드 전체를 밀어낸다. 어느 파라미터가 문제인지는 앞머리에 적힌다.
_PROVIDER_MESSAGE_CHARS = 400


def present_provider_message(message: str) -> str:
    """provider 설명을 관측용 한 줄로 — **마스킹을 끝낸 뒤에** 부른다.

    접기·자르기가 마스킹보다 앞서면 표시된 원문 구간과 문자열이 달라져 정확 일치 대조가 헛돌고,
    가려야 할 구간이 그대로 남는다. 그래서 이 순서가 정책이다: 가린다 → 접는다 → 자른다.
    """
    folded = " ".join(message.split())
    if len(folded) <= _PROVIDER_MESSAGE_CHARS:
        return folded
    return folded[: _PROVIDER_MESSAGE_CHARS - 1] + "…"


# ── 구간 마스킹(전문 반출 콜 안의 원문 블록) ────────────────────────
# 해시 표기 길이 — 같은 블록인지 되짚기에 충분하고 진단 줄이 읽히는 선.
_DIGEST_CHARS = 12


@dataclass(frozen=True)
class ObservedRedaction:
    """관측 사본에서만 가릴 원문 구간 — **조립 지점이 표시한다**.

    `text`는 프롬프트에 실린 그대로의 블록이다(정확 일치 대조). 구간을 아는 곳이 표시하므로 관측
    층이 "자막처럼 생긴 것"을 추측할 필요가 없다 — 추측은 오누락이 곧 유출이고, 과검출은 진단을
    통째로 지운다. 표시가 프롬프트와 어긋나면 아무것도 바뀌지 않는다(발신 원문은 어차피 불변).

    남는 것은 진단 메타뿐이다: 종류·줄 수·글자 수·콘텐츠 해시. 같은 자막이 여러 콜에 실렸는지는
    해시로 되짚고, 얼마나 실렸는지는 줄 수·글자 수로 읽는다.
    """

    text: str
    label: str = "자막"
    lines: int = 0

    @property
    def digest(self) -> str:
        return input_hash(self.text)

    @property
    def placeholder(self) -> str:
        return (
            f"[{self.label} {self.lines}줄 마스킹 · {len(self.text)}자 · "
            f"sha256:{self.digest[:_DIGEST_CHARS]}]"
        )


# 마스킹 표시 채널(스레드-로컬) — 유닛·라운드 좌표와 같은 관례다: 조립 지점이 콜을 감싸며 세팅하고
# 레코드 생산이 읽는다. 클라이언트 경계(무상태 단발 `complete`/`complete_structured`)에 인자를
# 더하지 않는 이유는 그 계약이 "모델에 무엇을 보내는가"의 자리이기 때문이다 — 관측 사본을 어떻게
# 가릴지는 발신 계약이 아니고, 인자로 얹으면 그 경계를 구현하는 모든 대역이 관측 인자를 알아야 한다.
# 유닛 하나가 워커 스레드 하나에서 통째로 도므로 스레드-로컬이 정확하다(전역이면 서로를 덮는다).
_REDACTION_SCOPE = threading.local()


def current_redactions() -> tuple[ObservedRedaction, ...]:
    """현재 스레드에 표시된 마스킹 구간(없으면 빈 튜플)."""
    return getattr(_REDACTION_SCOPE, "segments", ())


@contextmanager
def observed_redactions(*segments: ObservedRedaction) -> Iterator[None]:
    """이 블록 안의 LLM 콜 관측 사본에서 `segments`를 가린다(중첩 시 누적).

    빈 구간은 무시한다 — 빈 문자열을 대조하면 프롬프트 전체가 표시로 덮인다.
    """
    previous = current_redactions()
    _REDACTION_SCOPE.segments = previous + tuple(s for s in segments if s.text)
    try:
        yield
    finally:
        _REDACTION_SCOPE.segments = previous


def mask_redactions(text: str, segments: tuple[ObservedRedaction, ...]) -> tuple[str, int]:
    """관측 사본 마스킹 — (가린 사본, 적용된 구간 수). 원본 문자열은 건드리지 않는다."""
    if not text or not segments:
        return text, 0
    applied = 0
    masked = text
    for segment in segments:
        if segment.text and segment.text in masked:
            masked = masked.replace(segment.text, segment.placeholder)
            applied += 1
    return masked, applied


@dataclass(frozen=True)
class LlmCallRecord:
    """단일 LLM 호출의 관측 레코드 — 본문은 **차등 탑재**.

    `prompt_digest`는 (system + user)의 콘텐츠 해시다(마스킹 콜에서도 재현·중복 판별의 축).
    `system_body`·`user_body`·`response_body`는 전문 반출이 허용된 콜에서만 채워진다 — 채움 판정은
    `build_call_record`가 하고, 자막 계열 레코드는 생산 시점부터 빈 문자열이다(구조적 보장).

    ⚠️ 해시·길이·토큰은 **발신 원문 기준**이다. 본문에 구간 마스킹이 적용돼도 이 축들은 변하지
    않는다 — 관측 사본이 바뀌었다고 재현 키나 규모 지표가 흔들리면 마스킹이 진단을 망가뜨린다.
    """

    model: str
    role: str
    latency_ms: int
    ok: bool
    prompt_digest: str
    prompt_chars: int
    response_chars: int = 0
    prompt_tokens: int | None = None
    completion_tokens: int | None = None
    total_tokens: int | None = None
    # 추론 모델의 사고 토큰(provider usageMetadata 유래). 응답 본문에는 안 보이지만 **청구된다** —
    # 별 축으로 싣지 않으면 관측 비용이 실제 청구보다 상시 작게 잡힌다.
    thinking_tokens: int | None = None
    # 입력 토큰 중 **저장된 접두에서 재사용된** 몫(provider 계량). 청구가 이 몫만 할인가라,
    # 캐싱이 실제로 걸렸는지를 이 값 없이는 말할 수 없다 — 프롬프트 순서를 고쳐도 효과가
    # 지표에 안 보이면 고쳤는지 알 방법이 없다.
    cached_tokens: int | None = None
    attempts: int = 1
    error: str = ""  # 예외 **종류명**만(메시지 금지 — 응답 본문이 섞여 나올 수 있다)
    # provider가 적어 보낸 실패 이유. 종류명만으로는 "왜 죽었나"가 기록에 없어, 원인을 손으로
    # 다시 재현해야 알 수 있던 자리다.
    #   - `http_status` : 응답 상태. 200인데 ok=False면 응답은 왔는데 산출이 비었다는 뜻이다.
    #   - `provider_code`: provider가 정한 **닫힌 어휘**(INVALID_ARGUMENT 등) — 요청 내용이 섞일
    #     수 없어 콜 계열과 무관하게 항상 싣는다.
    #   - `provider_message`: 자유 문면이라 요청 일부가 되돌아 실려 올 수 있다 — **본문과 같은
    #     반출 정책**을 받는다(마스킹 콜에서는 빈 문자열).
    http_status: int | None = None
    provider_code: str = ""
    provider_message: str = ""
    # 콜 목적(비원문 식별자 — 예: "enrich:structure"·"glossary:judge"). 빈 값 = 티어 role로 표시.
    purpose: str = ""
    # 유닛·루프 좌표(비원문 식별자 — 러너·하네스 루프가 세팅한 스레드 채널에서 생산 시점에 스탬프).
    # 관측이 "이 콜이 어느 유닛의 몇 라운드인가"를 되접는 축 — 병렬 디스패치에서 시간 인접이 죽는다.
    unit: str = ""
    loop_round: int | None = None
    # 본문(차등 반출 — body_export_allowed(purpose)일 때만 채워진다. 표시된 원문 구간은 가려진다).
    system_body: str = ""
    user_body: str = ""
    response_body: str = ""
    # 본문에서 가린 구간 수(0 = 마스킹 없음). 표시가 실제로 걸렸는지 관측에서 확인되는 축이다.
    redacted_blocks: int = 0


def prompt_digest(system: str, user: str) -> str:
    """프롬프트 콘텐츠 해시 — 마스킹 콜에서 관측에 나가는 유일한 프롬프트 표현."""
    return input_hash([system, user])


def build_call_record(
    *,
    model: str,
    role: str,
    latency_ms: int,
    ok: bool,
    system: str,
    user: str,
    response_text: str = "",
    prompt_tokens: int | None = None,
    completion_tokens: int | None = None,
    total_tokens: int | None = None,
    thinking_tokens: int | None = None,
    cached_tokens: int | None = None,
    attempts: int = 1,
    error: str = "",
    purpose: str = "",
    http_status: int | None = None,
    provider_code: str = "",
    provider_message: str = "",
) -> LlmCallRecord:
    """호출 1건 → 관측 레코드 — **본문 차등 탑재가 여기서 강제된다**(생산 지점 마스킹).

    해시·길이는 항상 **발신 원문**으로 계산하고, 본문은 `body_export_allowed(purpose)`일 때만
    싣는다. 마스킹 콜의 본문 인자는 레코드에 닿지 않고 버려진다 — sink가 아니라 생산이 경계다.
    본문을 싣는 콜에도 표시된 원문 구간은 사본에서만 가려진다(발신 프롬프트는 인자 그대로).

    provider 실패 설명도 **본문과 같은 취급**이다: 자유 문면이라 요청의 일부가 되돌아 실려 올 수
    있어, 반출 허용 콜에서만 싣고 표시된 구간을 가린 뒤 길이를 자른다(자르기가 마스킹보다 앞서면
    대조할 문자열이 잘려 나가 마스킹이 헛돈다). 닫힌 어휘인 코드는 그 정책 밖이다.
    """
    allowed = body_export_allowed(purpose)
    redactions = current_redactions() if allowed else ()
    masked_system, system_hits = mask_redactions(system, redactions)
    masked_user, user_hits = mask_redactions(user, redactions)
    masked_response, response_hits = mask_redactions(response_text, redactions)
    masked_message, message_hits = mask_redactions(provider_message, redactions)
    return LlmCallRecord(
        model=model,
        role=role,
        latency_ms=latency_ms,
        ok=ok,
        prompt_digest=prompt_digest(system, user),
        prompt_chars=len(system) + len(user),
        response_chars=len(response_text),
        prompt_tokens=prompt_tokens,
        completion_tokens=completion_tokens,
        total_tokens=total_tokens,
        thinking_tokens=thinking_tokens,
        cached_tokens=cached_tokens,
        attempts=attempts,
        error=error,
        purpose=purpose,
        # 좌표는 콜사이트 관통 없이 채널에서 — 러너(유닛)·하네스 루프(라운드)가 세팅한다.
        unit=current_unit() or "",
        loop_round=current_loop_round(),
        system_body=masked_system if allowed else "",
        user_body=masked_user if allowed else "",
        response_body=masked_response if allowed else "",
        redacted_blocks=system_hits + user_hits + response_hits + message_hits,
        http_status=http_status,
        provider_code=provider_code,
        provider_message=present_provider_message(masked_message) if allowed else "",
    )


@dataclass(frozen=True)
class LlmAttemptRecord:
    """전송 시도 1건의 실패 — **응답을 못 받았어도 청구는 나갈 수 있는** 호출의 관측 자리.

    콜 레코드(`LlmCallRecord`)는 호출 1건 = 이벤트 1건이라, 재시도 3회 끝에 성공한 호출이나
    타임아웃으로 죽은 호출의 **중간 시도**가 관측에 안 남는다. 서버가 완료한 응답을 우리가 못 받은
    경우까지 무기록이 되면 청구서와 관측이 갈리고, 그 차이는 사후에 복원할 방법이 없다.

    ⚠️ `error`는 예외 **종류명**만 싣는다(메시지 금지 — 응답 본문이 되돌아 실려 오는 경우가 있다).
    provider가 적어 보낸 이유는 그 위험을 계열별 반출 정책으로 다루는 별 축(`provider_*`)에 싣는다.
    """

    model: str
    method: str  # generateContent · predict
    attempt: int  # 1-기반 시도 번호
    status: int  # HTTP status. 0 = 응답 없음(타임아웃·연결 실패)
    error: str  # 예외 종류명 또는 `http_<status>`
    retrying: bool  # 이 실패가 재시도로 이어졌는가(False = 소진·비재시도 상태 = 호출 종결)
    latency_ms: int = 0
    unit: str = ""
    loop_round: int | None = None
    # 콜 계열(비원문 식별자) — 어느 계열이 튕겼는지가 시도 축에서도 보여야 한다. 반출 판정 축이기도
    # 하다(아래 설명 필드).
    purpose: str = ""
    # provider가 적어 보낸 실패 이유 — 코드는 닫힌 어휘라 항상, 설명은 자유 문면이라 본문과 같은
    # 반출 정책을 받는다(`build_call_record` 설명 참조).
    provider_code: str = ""
    provider_message: str = ""


def build_attempt_record(
    *,
    model: str,
    method: str,
    attempt: int,
    status: int,
    error: str,
    retrying: bool,
    latency_ms: int = 0,
    purpose: str = "",
    provider_code: str = "",
    provider_message: str = "",
) -> LlmAttemptRecord:
    """시도 실패 1건 → 관측 레코드(좌표는 콜 레코드와 같은 채널에서 스탬프)."""
    allowed = body_export_allowed(purpose)
    masked_message, _ = mask_redactions(provider_message, current_redactions() if allowed else ())
    return LlmAttemptRecord(
        model=model,
        method=method,
        attempt=attempt,
        status=status,
        error=error,
        retrying=retrying,
        latency_ms=latency_ms,
        unit=current_unit() or "",
        loop_round=current_loop_round(),
        purpose=purpose,
        provider_code=provider_code,
        provider_message=present_provider_message(masked_message) if allowed else "",
    )


@runtime_checkable
class LlmObserver(Protocol):
    """호출 레코드 sink(관측 백엔드 경계). 예외를 던지지 않는 것이 계약이다."""

    def record(self, call: LlmCallRecord) -> None: ...


@runtime_checkable
class LlmAttemptSink(Protocol):
    """시도 실패 축을 함께 받는 sink(선택 확장 — 구현하지 않은 sink는 콜 축만 받는다)."""

    def record_attempt(self, attempt: LlmAttemptRecord) -> None: ...


def emit_attempt(observer: LlmObserver | None, attempt: LlmAttemptRecord) -> None:
    """시도 실패를 sink로 흘린다 — 시도 축을 구현한 sink만, 예외는 삼킨다.

    선택 확장으로 둔 이유는 관측 축을 늘리는 것이 sink 구현을 깨뜨리면 안 되기 때문이다(관측이
    파이프라인을 죽이지 않는다는 규율의 연장 — 여기서 터지면 실패한 호출이 예외 하나로 더 크게
    실패한다).
    """
    if observer is None:
        return
    sink = getattr(observer, "record_attempt", None)
    if sink is None:
        return
    try:
        sink(attempt)
    except Exception:  # 관측 실패가 호출 경로를 죽이지 않는다.
        return


@dataclass
class CollectingLlmObserver:
    """수집 sink — 런 단위 실측(콜 수·토큰) 집계와 결정적 테스트에 쓴다."""

    calls: list[LlmCallRecord] = None  # type: ignore[assignment]
    attempt_failures: list[LlmAttemptRecord] = field(default_factory=list)

    def __post_init__(self) -> None:
        if self.calls is None:
            self.calls = []

    def record(self, call: LlmCallRecord) -> None:
        self.calls.append(call)

    def record_attempt(self, attempt: LlmAttemptRecord) -> None:
        self.attempt_failures.append(attempt)

    # ── 집계(스모크 실측 보고 축) ──────────────────────────────────
    def total_calls(self) -> int:
        return len(self.calls)

    def calls_by_role(self) -> dict[str, int]:
        counts: dict[str, int] = {}
        for call in self.calls:
            counts[call.role] = counts.get(call.role, 0) + 1
        return counts

    def tokens_by_model(self) -> dict[str, tuple[int, int]]:
        """모델별 (프롬프트 토큰, 산출 토큰) 합계 — 비용 산정 입력.

        산출 쪽은 **응답 토큰 + 사고 토큰**이다. 사고 토큰은 응답 본문에 보이지 않지만 산출 단가로
        청구되므로, 응답 토큰만 세면 이 집계가 청구서보다 상시 작다(추론 모델일수록 크게 벌어진다).
        """
        totals: dict[str, tuple[int, int]] = {}
        for call in self.calls:
            prompt, completion = totals.get(call.model, (0, 0))
            totals[call.model] = (
                prompt + (call.prompt_tokens or 0),
                completion + (call.completion_tokens or 0) + (call.thinking_tokens or 0),
            )
        return totals

    def failed_attempts(self) -> int:
        """무응답·오류 시도 수 — 청구 가능성이 있는데 산출을 못 받은 호출의 규모."""
        return len(self.attempt_failures)


@dataclass
class FanoutLlmObserver:
    """여러 sink에 같은 레코드를 흘린다(수집 집계 + 원격 export 병행).

    한 sink의 실패가 다른 sink를 막지 않는다 — 관측은 파이프라인을 죽이지 않는다.
    """

    sinks: tuple[LlmObserver, ...] = ()

    def record(self, call: LlmCallRecord) -> None:
        for sink in self.sinks:
            try:
                sink.record(call)
            except Exception:  # 관측 실패가 호출 경로를 죽이지 않는다.
                continue

    def record_attempt(self, attempt: LlmAttemptRecord) -> None:
        for sink in self.sinks:
            emit_attempt(sink, attempt)
