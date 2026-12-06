"""자막 트랙 운영 임계 — 파이프라인 config 주입(코드 기본값 금지 · 값은 🔴 운영 튜닝).

`JobConfigSnapshot`은 공통 필드(모델·stale·T·격리율)만 담는다(재정의 금지). 자막 전용 운영
임계(재현율 하한·K회·버퍼 k)는 이 슬라이스가 config `[profiles.<p>.subtitle]`에서 로드해 노드에
생성자 주입한다 — 값 자체는 운영 튜닝(🔴), 이 슬라이스는 위치·주입 채널만 강제.

⚠️ 코드 기본값 금지 — 필수 키 결손이면 JobRejected(빈 실행 금지).
예외(기본값 보유)는 다섯이다: `enrich_repair_k`(확정값 K=2 — 튜닝 대상 아님)와, 나중에 추가돼
기존 프로파일 호환을 위해 기본값을 둔 `enrich_retry_k`·`enrich_reject_alert_ratio`·
`score_future_evidence_cap`·`derive_recall_retry_k`. 🔴 튜닝 값인 `score_future_evidence_cap`·
`derive_recall_retry_k`는 운영 프로파일에 **명시**해야 하고(어떤 값으로 돌았는지의 감사 축) 그 명시를
`tests/test_prod_profile.py`가 지킨다 — 기본값은 로컬 프로파일의 마이그레이션 완충일 뿐이다.
`derive_recall_retry_k`의 기본값이 0(끔)인 것은 결손이 비용을 늘리는 방향으로 해석되지 않게 하기 위해서다.
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Any

from orchestration.errors import JobRejected

REQUIRED_SUBTITLE_KEYS = ("derive_retry_k", "buffer_k")
# 산출량 신호 기준은 비율이라 정수 키와 검증 규칙이 다르다(0 초과 1 미만의 실수).
RECALL_SIGNAL_RATIO_KEY = "recall_signal_ratio"


@dataclass(frozen=True)
class SubtitleConfig:
    """자막 트랙 운영 임계 스냅샷(잡 설정 주입 — 감사).

    - `derive_retry_k`       : 전체 실패(파싱 깨짐·호출 실패) 시 결정적 재호출 횟수 K.
    - `derive_recall_retry_k`: 산출량 신호 기준 미만일 때 재현율 강화 문면으로 다시 뽑는 횟수(0 = 끔).
                               파싱 실패 재호출과 따로 둔다 — 한 값을 공유하던 동안 운영은 형식 실패
                               대비로 둔 K=2를 산출량 미달에도 써서, 같은 문면으로 두 번 더 불러 파생
                               단계 비용의 약 3분의 2를 썼다(실측 — 인용이 전량 떨어지던 시기라 미달이
                               상시였다).
    - `buffer_k`             : 구간 생성 시 버퍼 회차 수(구간 끝+k — 검역 미래 증거).
    - `recall_signal_ratio`  : 산출량 참고 신호 기준(그라운딩 사실 수 / 자막 대사 줄 수). 미만이면
                               「모델이 덜 뽑았을 가능성」 신호만 남긴다 — 차단·강등 아님.
    - `enrich_repair_k`      : enrich 수리 루프 상한(2 확정 — 튜닝 대상 아님).
    - `enrich_retry_k`       : 보강 구조화 생성 실패(앵커 부재·파싱 깨짐) 시 결정적 재호출 횟수.
                               파생의 `derive_retry_k`와 같은 관례이나 호출 지점이 달라 따로 둔다.
    - `enrich_reject_alert_ratio` : 보강 후보 반려율 경보선(관측 전용 — 게이팅 아님). 이 비율을
                               넘으면 판정 detail에 경보 표식이 붙는다. 전건 반려가 정상처럼
                               보이던 관측 불능을 닫는 값이라 차단·강등에는 쓰지 않는다.
    """

    derive_retry_k: int
    buffer_k: int
    recall_signal_ratio: float
    derive_recall_retry_k: int = 0
    enrich_repair_k: int = 2
    enrich_retry_k: int = 2
    enrich_reject_alert_ratio: float = 0.5
    # 검역 채점의 미래 자막 사실 주입 상한 — 전량 주입은 콜당 프롬프트가 이후 회차 수에 비례해
    # 자라 채점 비용이 회차 수 제곱이 된다(25화 실측 콜당 24.5K 토큰). 선별은 delta 엔티티 언급
    # 우선(score 노드), 이 값은 절단선이다(값 🔴 — 장편 온보딩 전 재측정).
    score_future_evidence_cap: int = 40


def load_subtitle_config(config_path: str | Path, profile: str) -> SubtitleConfig:
    """config 파일 `[profiles.<profile>.subtitle]`에서 자막 운영 임계를 로드·검증한다.

    결손 = JobRejected(코드 기본값 금지). 값은 config가 공급(🔴 운영 튜닝).
    """
    import tomllib

    path = Path(config_path)
    if not path.is_file():
        raise JobRejected(f"config 파일 부재: {path}")
    try:
        doc = tomllib.loads(path.read_text(encoding="utf-8"))
    except (tomllib.TOMLDecodeError, OSError) as exc:
        raise JobRejected(f"config 파싱 실패: {path} ({exc})") from exc
    return build_subtitle_config(doc, profile)


def build_subtitle_config(doc: dict[str, Any], profile: str) -> SubtitleConfig:
    """파싱된 config 문서에서 자막 운영 임계를 구성·검증한다(테스트 직접 주입 경로)."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    subtitle = body.get("subtitle") if isinstance(body, dict) else None
    if not isinstance(subtitle, dict):
        raise JobRejected(f"프로파일 {profile!r} [subtitle] 결손(자막 운영 임계 주입 필수)")

    values: dict[str, int] = {}
    for key in REQUIRED_SUBTITLE_KEYS:
        value = subtitle.get(key)
        # bool은 int 서브타입이라 배제. K·버퍼는 양의 정수.
        if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
            raise JobRejected(f"프로파일 {profile!r} subtitle.{key} 결손/무효(양의 정수 필요)")
        values[key] = value

    ratio = subtitle.get(RECALL_SIGNAL_RATIO_KEY)
    # 비율이라 1 이상은 무의미하다(사실 수가 대사 줄 수를 넘으라는 요구가 된다).
    if isinstance(ratio, bool) or not isinstance(ratio, (int, float)) or not 0 < ratio < 1:
        raise JobRejected(
            f"프로파일 {profile!r} subtitle.{RECALL_SIGNAL_RATIO_KEY} 결손/무효(0 초과 1 미만 실수)"
        )

    recall_retry_k = subtitle.get("derive_recall_retry_k", 0)
    # 0이 정상값(끔)이라 양의 정수 규칙이 아니다.
    if not isinstance(recall_retry_k, int) or isinstance(recall_retry_k, bool) or recall_retry_k < 0:
        raise JobRejected(
            f"프로파일 {profile!r} subtitle.derive_recall_retry_k 무효(0 이상 정수)"
        )

    repair_k = subtitle.get("enrich_repair_k", 2)
    if not isinstance(repair_k, int) or isinstance(repair_k, bool) or repair_k <= 0:
        raise JobRejected(f"프로파일 {profile!r} subtitle.enrich_repair_k 무효(양의 정수)")

    retry_k = subtitle.get("enrich_retry_k", 2)
    if not isinstance(retry_k, int) or isinstance(retry_k, bool) or retry_k <= 0:
        raise JobRejected(f"프로파일 {profile!r} subtitle.enrich_retry_k 무효(양의 정수)")

    alert_ratio = subtitle.get("enrich_reject_alert_ratio", 0.5)
    if isinstance(alert_ratio, bool) or not isinstance(alert_ratio, (int, float)):
        raise JobRejected(f"프로파일 {profile!r} subtitle.enrich_reject_alert_ratio 무효(0~1 실수)")
    if not 0 < alert_ratio <= 1:
        raise JobRejected(f"프로파일 {profile!r} subtitle.enrich_reject_alert_ratio 무효(0 초과 1 이하)")

    evidence_cap = subtitle.get("score_future_evidence_cap", 40)
    if not isinstance(evidence_cap, int) or isinstance(evidence_cap, bool) or evidence_cap <= 0:
        raise JobRejected(
            f"프로파일 {profile!r} subtitle.score_future_evidence_cap 무효(양의 정수)"
        )

    return SubtitleConfig(
        derive_retry_k=values["derive_retry_k"],
        buffer_k=values["buffer_k"],
        recall_signal_ratio=float(ratio),
        derive_recall_retry_k=recall_retry_k,
        enrich_repair_k=repair_k,
        enrich_retry_k=retry_k,
        enrich_reject_alert_ratio=float(alert_ratio),
        score_future_evidence_cap=evidence_cap,
    )
