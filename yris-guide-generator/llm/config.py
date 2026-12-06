"""실 LLM 클라이언트 운영 파라미터 주입 — 잡 설정의 `[profiles.<p>.llm]` 섹션 로더.

**코드 기본값 금지**: 타임아웃·재시도·**런 단위 콜 상한**은 과금과 직결되는
운영 자산이라 값을 코드에 박으면 조용한 정책이 된다. 필수 키가 하나라도 비면 `JobRejected`
(빈 실행 금지 — `load_song_link_config`와 동형·같은 TOML 파일의 별개 섹션).

콜 상한이 이 섹션에 있는 이유: 페이크 클라이언트 시절에는 호출이 공짜라 상한이 필요 없었지만, 실
클라이언트에서는 **루프 결함 하나가 그대로 청구서**다. 상한 초과는 조용히 멈추는 것이 아니라 명시
실패(`LlmCallBudgetExceeded`)로 끊는다 — 잡이 죽는 편이 무한 과금보다 낫다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from orchestration.errors import JobRejected

if TYPE_CHECKING:
    from collections.abc import Mapping

LLM_SECTION = "llm"
THINKING_SECTION = "thinking"
THINKING_DEFAULT_KEY = "default"
MAX_OUTPUT_TOKENS_KEY = "max_output_tokens"
# 상위 추론 티어가 받는 등급 어휘 — **provider 전체의 합집합**이다. `dynamic`(모델 자율)은 넣지
# 않는다: 실측에서 느리고 일탈이 많았다(구조화 추출 기준 90초·기준 이탈 19건 대 고정값 20초대·3~4건).
#
# 여기서 provider별로 가르지 않는 이유는 **용도→provider 대응을 설정 로드 시점에 모르기** 때문이다
# (용도는 호출부가 정하고 provider는 모델 배정이 정한다). 자기가 못 받는 등급은 각 클라이언트가
# 거부한다 — 어느 쪽이든 조용히 무시되는 경로는 없다.
THINKING_LEVELS: frozenset[str] = frozenset(
    {"none", "low", "medium", "high", "xhigh", "max"}
)


@dataclass(frozen=True)
class LlmClientConfig:
    """실 LLM 호출 운영 파라미터 스냅샷(전부 잡 설정 주입 — 코드 기본값 없음).

    - `call_budget`        : **런 단위** 청구 대상 호출 상한(생성·structured·임베딩 합산). 초과 =
                             명시 실패. 잔량은 카운터가 들고 있고 런 종료와 함께 사라진다.
    - `timeout_seconds`    : 단일 호출 타임아웃(응답 대기 상한).
    - `max_retries`        : 재시도 상한 — **429/503만** 대상이다(멱등 재요청).
    - `retry_base_seconds` : 지수 백오프 기준(base × 2^attempt).
    """

    call_budget: int
    # 회차당 가산 예산. 상한이 고정값이면 회차 수가 늘 때 같은 자리에서 다시 막힌다 —
    # 실측: 25화 온보딩 완주에 9,227콜이 필요한데 고정 3,000에서 끊겨 물질화 번역이 전량
    # 거부됐고, 그 거부가 「번역 실패」로 위장돼 격리율 차단으로 나타났다.
    call_budget_per_episode: int
    timeout_seconds: float
    max_retries: int
    retry_base_seconds: float
    # 호출 간 최소 간격(초). 러너 워커가 여럿이면 이 값이 실질 분당 한도를 정한다 — 없으면
    # 워커 수만큼 동시에 나가 429를 맞고, 그 압박이 서버 지연으로 돌아온다(실측). 0 = 무제한.
    min_interval_seconds: float
    # 용도별 **사고 강도**. `thinking_default`가 표에 없는 용도의 값이다.
    #
    # 값은 **정수 또는 등급 문자열**이다 — provider가 세대별로 다른 파라미터를 쓰기 때문이다:
    # 경량 티어는 토큰 상한(`thinkingBudget`, 0 = 완전히 끔)을 받고, 상위 추론 티어는 등급
    # (`thinkingLevel` = low·medium·high)을 받는다. **둘은 같은 축이 아니다** — 경량의 0과 상위의
    # low는 강도가 다르다. 한 형태로 통일해 적으면 어느 한쪽 모델에서 값이 먹지 않는다.
    #
    # 이 축이 없던 동안 전 호출이 provider 기본 사고 예산 하나를 공유했고, 실측에서 사고 토큰이
    # 청구 산출의 86%를 먹었다 — 번역처럼 스키마가 닫히고 정본 표기가 이미 주입되는 기계적 변환에도
    # 사고가 출력의 7.6배 붙었다. 사고는 응답 본문에 안 보이면서 산출 단가로 청구되므로, 예산을 안
    # 정하는 것은 "얼마가 나갈지 정하지 않는 것"이다.
    #
    # 축이 **용도**인 이유: 모델이 아니다. 같은 모델이 채점도 하고 번역도 하는데 필요한 사고량이
    # 다르고, 모델을 바꿔도 그 자리의 성격은 그대로다.
    thinking_default: int | str
    thinking_budgets: Mapping[str, int | str]
    # 용도별 응답 대기 상한(용도 접두 → 초). 없으면 `timeout_seconds`. 추출 콜은 정상일 때 90%가
    # 22초 안에 끝나는데 상한이 150초면 서버에서 멈춘 요청 하나가 재시도 사다리째 15분을 먹는다
    # (실측 진격거 38~94: 타임아웃 244건 × 150초). 요약처럼 긴 산출은 상한을 그대로 둔다.
    timeout_by_purpose: Mapping[str, float] = field(default_factory=dict)
    # 응답 길이 상한(토큰 — **사고 포함**). 이 값을 요청에 반드시 싣는 provider(Anthropic)가 배정될
    # 때만 필요해 선택 키다 — 필수로 두면 그 provider를 안 쓰는 설정·픽스처가 전부 거부된다. 그
    # provider를 쓰면서 비워 두면 조립이 거부한다(`pipeline.production`). 코드 기본값으로 채우지 않는다:
    # 작으면 응답 JSON이 잘려 재호출을 태우고, 크면 멈춘 요청이 응답 대기 상한까지 매달린다.
    max_output_tokens: int | None = None

    def timeout_for(self, purpose: str) -> float:
        """이 용도의 응답 대기 상한 — 표의 **가장 긴 접두**가 이긴다(「materialize:localize」 >
        「materialize」). 표에 없으면 기본값."""
        best: tuple[int, float] | None = None
        for prefix, seconds in self.timeout_by_purpose.items():
            matches = purpose == prefix or purpose.startswith(prefix + ":")
            if matches and (best is None or len(prefix) > best[0]):
                best = (len(prefix), seconds)
        return best[1] if best is not None else self.timeout_seconds

    def thinking_for(self, purpose: str) -> int | str:
        """이 용도의 사고 강도 — 표의 **가장 긴 접두**가 이긴다(응답 대기 상한과 같은 규칙). 표에 없으면
        기본값(모르는 용도를 0으로 접지 않는다 — 사고가 필요한 자리가 조용히 꺼지면 품질이 말없이
        내려간다).

        접두인 이유: 추출 용도는 블록마다 이름이 갈리고(`extract:<블록>`) 거부 사유를 실은 재시도에
        `:retry`가 붙는다. 정확 일치만 보면 그 열여섯 가지를 표에 낱낱이 적어야 하고, 하나라도 빠진
        재시도 콜은 기본값으로 떨어져 첫 콜과 다른 강도로 돈다.
        """
        best: tuple[int, int | str] | None = None
        for prefix, value in self.thinking_budgets.items():
            matches = purpose == prefix or purpose.startswith(prefix + ":")
            if matches and (best is None or len(prefix) > best[0]):
                best = (len(prefix), value)
        return best[1] if best is not None else self.thinking_default


def load_llm_config(doc: dict[str, Any], profile: str) -> LlmClientConfig:
    """활성 프로파일의 `[profiles.<p>.llm]`에서 클라이언트 파라미터를 로드·검증한다."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    if not isinstance(body, dict):
        raise JobRejected(f"프로파일 형식 오류: {profile!r}")
    section = body.get(LLM_SECTION)
    if not isinstance(section, dict):
        raise JobRejected(
            f"프로파일 {profile!r} [llm] 섹션 결손(코드 기본값 금지 — 콜 상한은 과금 정책이다)"
        )
    thinking_default, thinking_budgets = _load_thinking(section, profile)
    return LlmClientConfig(
        call_budget=_require_positive_int(section, "call_budget", profile),
        call_budget_per_episode=_require_positive_int(
            section, "call_budget_per_episode", profile
        ),
        timeout_seconds=_require_positive_number(section, "timeout_seconds", profile),
        max_retries=_require_non_negative_int(section, "max_retries", profile),
        retry_base_seconds=_require_positive_number(section, "retry_base_seconds", profile),
        min_interval_seconds=_require_non_negative_number(section, "min_interval_seconds", profile),
        thinking_default=thinking_default,
        thinking_budgets=thinking_budgets,
        timeout_by_purpose=_load_timeouts(section, profile),
        max_output_tokens=(
            _require_positive_int(section, MAX_OUTPUT_TOKENS_KEY, profile)
            if MAX_OUTPUT_TOKENS_KEY in section
            else None
        ),
    )


def _load_timeouts(section: dict[str, Any], profile: str) -> dict[str, float]:
    """`[llm.timeout_seconds_by_purpose]` — 용도 접두별 응답 대기 상한(선택 — 없으면 빈 표)."""
    table = section.get("timeout_seconds_by_purpose")
    if table is None:
        return {}
    if not isinstance(table, dict):
        raise JobRejected(f"프로파일 {profile!r} [llm.timeout_seconds_by_purpose] 형식 오류(표 필요)")
    out: dict[str, float] = {}
    for key, value in table.items():
        if not isinstance(key, str) or not key.strip():
            raise JobRejected(f"프로파일 {profile!r} timeout_seconds_by_purpose 키 오류: {key!r}")
        if isinstance(value, bool) or not isinstance(value, (int, float)) or value <= 0:
            raise JobRejected(
                f"프로파일 {profile!r} timeout_seconds_by_purpose[{key!r}]는 양수여야 한다: {value!r}"
            )
        out[key.strip()] = float(value)
    return out


def _load_thinking(
    section: dict[str, Any], profile: str
) -> tuple[int | str, dict[str, int | str]]:
    """`[llm.thinking]` — 용도별 사고 강도 표 + 기본값. 섹션·기본값 결손은 거부(코드 기본값 금지).

    표 값은 **용도 문자열 그대로** 키로 쓴다(`materialize:localize` 같은 콜론 표기라 TOML에서
    따옴표가 필요하다).
    """
    body = section.get(THINKING_SECTION)
    if not isinstance(body, dict):
        raise JobRejected(
            f"프로파일 {profile!r} [llm.thinking] 섹션 결손"
            "(코드 기본값 금지 — 사고 강도는 과금 정책이다)"
        )
    if THINKING_DEFAULT_KEY not in body:
        raise JobRejected(f"프로파일 {profile!r} llm.thinking.default 결손")
    return (
        _require_thinking(body[THINKING_DEFAULT_KEY], THINKING_DEFAULT_KEY, profile),
        {
            key: _require_thinking(value, key, profile)
            for key, value in body.items()
            if key != THINKING_DEFAULT_KEY
        },
    )


def _require_thinking(value: Any, key: str, profile: str) -> int | str:
    """사고 강도 한 값 — 0 이상 정수(토큰 상한) 또는 등급 문자열. 음수·미지 등급은 거부."""
    if isinstance(value, bool):
        raise JobRejected(f"프로파일 {profile!r} llm.thinking.{key} 무효(참·거짓은 강도가 아니다)")
    if isinstance(value, int):
        if value < 0:
            raise JobRejected(f"프로파일 {profile!r} llm.thinking.{key} 무효(0 이상 정수 필요)")
        return value
    if isinstance(value, str) and value in THINKING_LEVELS:
        return value
    raise JobRejected(
        f"프로파일 {profile!r} llm.thinking.{key} 무효"
        f"(0 이상 정수 또는 {sorted(THINKING_LEVELS)} 중 하나 필요): {value!r}"
    )


def _require_positive_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    # bool은 int 서브타입이라 명시 배제(True/False를 파라미터로 오해석 방지).
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} llm.{key} 결손/무효(양의 정수 필요)")
    return value


def _require_non_negative_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    if not isinstance(value, int) or isinstance(value, bool) or value < 0:
        raise JobRejected(f"프로파일 {profile!r} llm.{key} 결손/무효(0 이상 정수 필요)")
    return value


def _require_non_negative_number(section: dict[str, Any], key: str, profile: str) -> float:
    value = section.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)) or value < 0:
        raise JobRejected(f"프로파일 {profile!r} llm.{key} 결손/무효(0 이상 실수 필요)")
    return float(value)


def _require_positive_number(section: dict[str, Any], key: str, profile: str) -> float:
    value = section.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} llm.{key} 결손/무효(양의 실수 필요)")
    return float(value)
