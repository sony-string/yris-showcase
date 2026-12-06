"""잡 설정 주입 — 파이프라인 config 활성 프로파일 로더 + 스냅샷.

활성 프로파일에서 **용도별 모델 배정·운영 임계·enrich 임계 T**를 로드해 잡 시작 시
`pipeline_job`에 스냅샷 기록한다(감사). **코드 기본값 금지** — 활성 프로파일 부재/필수 배정
결손이면 명시 거부한다(JobRejected — 케이스 21· 전역 확정).

TOML 형식(예시: `config/pipeline.example.toml`). 활성 프로파일 이름은 주입(env/CLI)받되,
프로파일 **내용**은 전부 명시돼야 한다 — 값이 하나라도 비면 거부(하드코딩 상수 금지).
운영 임계 값 자체(stale_seconds·전환 임계·T)는 🔴 운영 튜닝이나, 이 슬라이스는
위치·주입 채널만 강제하고 값은 config가 공급한다.
"""

from __future__ import annotations

import tomllib
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from orchestration.errors import JobRejected

# 용도별 필수 모델 배정 키(코드 기본값 금지). 하나라도 비면 거부.
REQUIRED_MODEL_ROLES = ("generation", "scoring", "subtitle_derive", "embedding")

# 선택 모델 배정 키 — 있으면 필수 키와 같은 규율(빈 값 거부·provider 짝 필수·한 모델 한 provider)로
# 검증해 스냅샷에 싣고, 없으면 스냅샷에 없다. 자막 줄거리(`subtitle_synopsis`)와 그 문장 검증
# (`subtitle_verify`)은 자막 사용 작품에서만 콜이 나간다. 필수에 넣으면 그 단계를 안 쓰는 모든 설정
# 파일·테스트 픽스처·로컬 설정이 한꺼번에 거부된다 — 대신 자막 사용 작품의 조립이 두 배정을 요구한다
# (`pipeline.production`). 코드 기본값으로 채우지 않는다.
OPTIONAL_MODEL_ROLES = ("subtitle_synopsis", "subtitle_verify", "generation_refusal_fallback")

# 만드는 모델(`generation`)이 안전 분류기 거절로 답을 내지 않았을 때 **그 콜 하나만** 다시 보낼 모델
# (`llm.routing.RoutedLlmClient`). 없으면 종전대로 거절이 곧 실패다. 채점 모델로는 못 둔다 — 만드는 쪽과
# 판정하는 쪽이 같은 모델이 되면 생성·채점 분리가 깨진다. provider도 만드는 모델과 같아야 한다(판정
# provider로 새지 않게).
REFUSAL_FALLBACK_ROLE = "generation_refusal_fallback"

# 배정 가능한 provider. **모델 이름으로 추측하지 않는다** — 요청 방언·인증·사고 강도 표현이
# provider마다 다른데, 이름 규칙으로 고르면 모델을 새로 넣는 날 조용히 틀리고 틀리는 방향이
# 「다른 provider의 방언으로 요청」이다.
SUPPORTED_PROVIDERS = ("google", "openai", "anthropic")

# 격리율 전환 임계 맵의 필수 baseline 키(노드별 오버라이드는 선택).
ISOLATION_DEFAULT_KEY = "default"


@dataclass(frozen=True)
class JobConfigSnapshot:
    """잡 시작 시 스냅샷된 활성 config(감사·재현). `pipeline_job.config_snapshot`에 영속.

    - `models`             : 용도별 모델 배정(REQUIRED_MODEL_ROLES 전부 + 적힌 OPTIONAL_MODEL_ROLES).
    - `providers`          : 용도별 provider 배정(모델 표와 같은 키 집합 — 모델과 짝).
    - `stale_seconds`      : stale 무갱신 임계(생존성 자기 치유).
    - `enrich_threshold_t` : enrich 자동 promote 임계 T(동형 채널).
    - `isolation_transition_ratio` : 격리-진행형 단계별 전환 임계(default + 노드 오버라이드).
    - `unit_workers`       : 러너 유닛 병렬 워커 수(LLM-bound 노드 한정 — 단위 병렬).
    - `profile`            : 활성 프로파일 이름(감사).
    - `review_only`        : 검수 전용 — 이미 만든 회차만 다시 접는다(온보딩·새 회차 거부). OpenAI 대체
      프로파일처럼 새 작품을 만들 재료(자막 derive·줄거리)를 쓰지 않는 프로파일이 켠다. 생략 = 거짓.
    - `defer_embedding`    : 임베딩 미룸 — 임베딩 단계를 건너뛰고, 새 사실을 만들어 임베딩이 필요한 명령(사실
      단위 값 교정·카드 삭제·보강 승격)을 미소화로 남긴다. 임베딩 provider 키를 아예 못 쓸 때만 켠다.
      검수 전용 프로파일에서만 받는다(새 회차를 만드는 잡은 임베딩 없이 돌 수 없다). 생략 = 거짓.
    """

    profile: str
    models: dict[str, str]
    providers: dict[str, str]
    stale_seconds: int
    enrich_threshold_t: float
    isolation_transition_ratio: dict[str, float]
    unit_workers: int
    review_only: bool = False
    defer_embedding: bool = False

    def transition_ratio_for(self, node: str) -> float:
        """노드의 격리율 전환 임계 — 노드별 오버라이드 없으면 default."""
        return self.isolation_transition_ratio.get(
            node, self.isolation_transition_ratio[ISOLATION_DEFAULT_KEY]
        )

    def as_snapshot(self) -> dict[str, Any]:
        """`pipeline_job.config_snapshot` JSONB로 영속할 평문 dict."""
        return {
            "profile": self.profile,
            "models": dict(self.models),
            "providers": dict(self.providers),
            "stale_seconds": self.stale_seconds,
            "enrich_threshold_t": self.enrich_threshold_t,
            "isolation_transition_ratio": dict(self.isolation_transition_ratio),
            "unit_workers": self.unit_workers,
            "review_only": self.review_only,
            "defer_embedding": self.defer_embedding,
        }


def load_active_profile(config_path: str | Path, profile: str) -> JobConfigSnapshot:
    """config 파일에서 활성 프로파일을 로드·검증한다. 결손이면 JobRejected(코드 기본값 금지).

    파일 부재·프로파일 부재·필수 키 결손·타입 위반 = 전부 명시 거부(빈 실행 금지).
    """
    path = Path(config_path)
    if not path.is_file():
        raise JobRejected(f"config 파일 부재: {path}")
    try:
        doc = tomllib.loads(path.read_text(encoding="utf-8"))
    except (tomllib.TOMLDecodeError, OSError) as exc:
        raise JobRejected(f"config 파싱 실패: {path} ({exc})") from exc
    return build_snapshot(doc, profile)


def build_snapshot(doc: dict[str, Any], profile: str) -> JobConfigSnapshot:
    """파싱된 config 문서에서 활성 프로파일 스냅샷을 구성·검증한다(테스트 직접 주입 경로)."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    if not isinstance(body, dict):
        raise JobRejected(f"프로파일 형식 오류: {profile!r}")

    models = _require_models(body, profile)
    providers = _require_providers(body, profile, models)
    _check_refusal_fallback(models, providers, profile)
    thresholds = body.get("thresholds")
    if not isinstance(thresholds, dict):
        raise JobRejected(f"프로파일 {profile!r} thresholds 결손")

    stale_seconds = _require_positive_int(thresholds, "stale_seconds", profile)
    enrich_t = _require_ratio(thresholds, "enrich_threshold_t", profile)
    transition = _require_transition_ratios(thresholds, profile)

    runner = body.get("runner")
    if not isinstance(runner, dict):
        raise JobRejected(
            f"프로파일 {profile!r} runner 결손(코드 기본값 금지 — 활성 프로파일이 명시해야 한다)"
        )
    unit_workers = _require_positive_int(runner, "unit_workers", profile, section_name="runner")
    review_only = runner.get("review_only", False)
    if not isinstance(review_only, bool):
        raise JobRejected(f"프로파일 {profile!r} runner.review_only 무효(true/false 필요)")
    defer_embedding = runner.get("defer_embedding", False)
    if not isinstance(defer_embedding, bool):
        raise JobRejected(f"프로파일 {profile!r} runner.defer_embedding 무효(true/false 필요)")
    if defer_embedding and not review_only:
        raise JobRejected(
            f"프로파일 {profile!r} runner.defer_embedding은 review_only와만 켠다"
            "(새 회차는 임베딩 없이 못 만든다)"
        )

    return JobConfigSnapshot(
        profile=profile,
        models=models,
        providers=providers,
        stale_seconds=stale_seconds,
        enrich_threshold_t=enrich_t,
        isolation_transition_ratio=transition,
        unit_workers=unit_workers,
        review_only=review_only,
        defer_embedding=defer_embedding,
    )


def _require_models(body: dict[str, Any], profile: str) -> dict[str, str]:
    models = body.get("models")
    if not isinstance(models, dict):
        raise JobRejected(
            f"프로파일 {profile!r} models 결손(코드 기본값 금지 — 활성 프로파일이 명시해야 한다)"
        )
    resolved: dict[str, str] = {}
    for role in REQUIRED_MODEL_ROLES:
        value = models.get(role)
        if not isinstance(value, str) or not value.strip():
            raise JobRejected(f"프로파일 {profile!r} 필수 모델 배정 결손: {role}")
        resolved[role] = value
    for role in OPTIONAL_MODEL_ROLES:
        if role not in models:
            continue
        value = models[role]
        if not isinstance(value, str) or not value.strip():
            raise JobRejected(f"프로파일 {profile!r} 선택 모델 배정 무효(빈 값): {role}")
        resolved[role] = value
    return resolved


def _check_refusal_fallback(models: dict[str, str], providers: dict[str, str], profile: str) -> None:
    """거절 대체 모델 — 만드는 모델·채점 모델과 달라야 하고 provider는 만드는 모델과 같아야 한다."""
    fallback = models.get(REFUSAL_FALLBACK_ROLE)
    if fallback is None:
        return
    if fallback in (models["generation"], models["scoring"]):
        raise JobRejected(
            f"프로파일 {profile!r} {REFUSAL_FALLBACK_ROLE}={fallback!r} — 만드는 모델·채점 모델과 "
            "다른 모델이어야 한다(같으면 대체가 아니거나 생성·채점 분리가 깨진다)"
        )
    if providers[REFUSAL_FALLBACK_ROLE] != providers["generation"]:
        raise JobRejected(
            f"프로파일 {profile!r} {REFUSAL_FALLBACK_ROLE} provider {providers[REFUSAL_FALLBACK_ROLE]!r}가 "
            f"만드는 모델 provider {providers['generation']!r}와 다르다"
        )


def _require_providers(
    body: dict[str, Any], profile: str, models: dict[str, str]
) -> dict[str, str]:
    """용도별 provider 배정 — 모델 표와 **같은 키 집합**을 요구한다(코드 기본값 금지).

    한 모델이 두 용도에 배정되면서 provider가 갈리는 설정은 거부한다: 라우팅은 모델 이름이 키라
    그 상태로는 어느 쪽으로 보낼지가 설정에 적혀 있지 않은 것이고, 아무 쪽이나 고르면 방언이
    어긋난 요청이 나간다.
    """
    providers = body.get("providers")
    if not isinstance(providers, dict):
        raise JobRejected(
            f"프로파일 {profile!r} providers 결손"
            "(코드 기본값 금지 — 모델 이름으로 provider를 추측하지 않는다)"
        )
    resolved: dict[str, str] = {}
    by_model: dict[str, str] = {}
    for role in OPTIONAL_MODEL_ROLES:
        # 모델 없이 provider만 적힌 선택 용도는 지운 배정의 잔재다 — 짝이 갈린 표를 조용히 받지 않는다.
        if role in providers and role not in models:
            raise JobRejected(f"프로파일 {profile!r} provider만 있고 모델 배정이 없는 용도: {role}")
    for role, model in models.items():
        value = providers.get(role)
        if not isinstance(value, str) or value not in SUPPORTED_PROVIDERS:
            raise JobRejected(
                f"프로파일 {profile!r} provider 배정 결손/무효: {role}"
                f"({list(SUPPORTED_PROVIDERS)} 중 하나 필요, 실제: {value!r})"
            )
        if by_model.setdefault(model, value) != value:
            raise JobRejected(
                f"프로파일 {profile!r} 모델 {model!r}이 두 provider에 배정됐다"
                f"({by_model[model]}·{value}) — 라우팅은 모델 이름이 키다"
            )
        resolved[role] = value
    return resolved


def _require_positive_int(
    section: dict[str, Any], key: str, profile: str, *, section_name: str = "thresholds"
) -> int:
    value = section.get(key)
    # bool은 int의 서브타입이라 명시 배제(True/False를 임계로 오해석 방지).
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} {section_name}.{key} 결손/무효(양의 정수 필요)")
    return value


def _require_ratio(thresholds: dict[str, Any], key: str, profile: str) -> float:
    value = thresholds.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise JobRejected(f"프로파일 {profile!r} thresholds.{key} 결손/무효(0~1 실수 필요)")
    if not 0.0 <= float(value) <= 1.0:
        raise JobRejected(f"프로파일 {profile!r} thresholds.{key} 범위 위반(0~1)")
    return float(value)


def _require_transition_ratios(thresholds: dict[str, Any], profile: str) -> dict[str, float]:
    raw = thresholds.get("isolation_transition_ratio")
    if not isinstance(raw, dict) or ISOLATION_DEFAULT_KEY not in raw:
        raise JobRejected(
            f"프로파일 {profile!r} thresholds.isolation_transition_ratio.default 결손"
        )
    resolved: dict[str, float] = {}
    for node, value in raw.items():
        if isinstance(value, bool) or not isinstance(value, (int, float)) or not 0.0 <= value <= 1.0:
            raise JobRejected(
                f"프로파일 {profile!r} isolation_transition_ratio[{node}] 무효(0~1 실수)"
            )
        resolved[str(node)] = float(value)
    return resolved
