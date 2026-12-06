"""process 슬라이스 운영 파라미터 주입 — 잡 설정의 `[profiles.<p>.process]` 섹션 로더.

**코드 기본값 금지**. ④ 가공에 걸리는 운영 임계는 전부 미정(🔴 운영
튜닝)이며 이 슬라이스는 **위치·주입 채널만 강제**하고 값은 config가 공급한다. 필수
키가 하나라도 비면 `JobRejected`(빈 실행 금지 — `load_active_profile`과 동형). 공통 기반
`JobConfigSnapshot`은 건드리지 않는다 — 모델 배정(embedding 등)은 거기서, process 전용 운영
파라미터는 여기서(같은 TOML 파일, 별개 섹션).

주입 대상(전부 🔴 미정·초기 보수값 — 운영 임계):
  - `embedding_dimension`         : 임베딩 차원(gemini-embedding-001 = 3072, 잡 설정 주입).
  - `embedding_char_cap`          : 청크 문자 상한(임베딩 모델 입력 상한 대리 — 초과분만 분할).
  - `ko_name_coverage_threshold`  : KO 이름 커버리지 종료 조건 임계(④ 종료, 값 🔴).
  - `person_deterministic_stage_threshold` : 인물 결정적 단계(정확 키+퍼지) 승급률 경보 임계
                                    (비차단 마커. 커버리지는 음차가 채우므로 원천 고장이
                                    안 보인다, 값 🔴).
**관련도 선택 파라미터는 여기 없다**(k·유사도 임계·최근 창): 블록요약 compaction은 물질화 뷰 선택을
**동일 호출로 재현**하는 것이 계약이라, 값을 두 섹션이 따로 들면 같은 모듈을 불러도
선택이 갈린다(실측: process 0.5 vs materialize 0.6 — 재현 불성립). 값 원천은
`[profiles.<p>.materialize]` 하나이고, 구동 주체인 물질화가 `compact_block`에 그대로 주입한다.

격리율 전환 임계는 여기 두지 않는다 — 공통 기반 `JobConfigSnapshot.transition_ratio_for("process")`
가 소유하며 러너가 verdict 격리율에 적용한다(중복 knob 회피).
  - `recap_window_k`              : recap 고정 창 K화(아크 경계 없을 때 기본).
  - `rollup_interval_k`           : season-summary map-reduce 재통합 주기 K화(예시 12 = 확정 아님).
  - `sweep_min_episodes` / `sweep_min_frequency` : 용어 후보 스윕 오탐 감쇠 필터(값 🔴).
  - `season_summary_max_sentences` / `season_summary_max_chars` : 시즌 요약 길이 상한(
                                    03 `summaryDescription`이 회차 요약 승계 장문이 되는 경로 차단).
                                    프롬프트 문면에 명시 + 산출 **결정적 검증**의 공통 값이다.
  - `season_summary_retry_k`      : 길이 위반 시 재호출 횟수(초과하면 그 경계 요약은 격리 — 장문을
                                    잘라 게시하지 않는다. 절단은 문장 중간을 끊어 사실을 왜곡한다).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from orchestration.errors import JobRejected

PROCESS_SECTION = "process"


@dataclass(frozen=True)
class ProcessConfig:
    """process 운영 파라미터 스냅샷(전부 잡 설정 주입 — 코드 기본값 없음)."""

    embedding_dimension: int
    embedding_char_cap: int
    ko_name_coverage_threshold: float
    person_deterministic_stage_threshold: float
    recap_window_k: int
    rollup_interval_k: int
    sweep_min_episodes: int
    sweep_min_frequency: int
    season_summary_max_sentences: int
    season_summary_max_chars: int
    season_summary_retry_k: int
    # 주제 키 근접 중복 **관측선**(판정선 아님) — 이 값 이상이면 「후보를 놓쳐 갈렸을 수 있다」로
    # 센다. 실측 유사도가 좁은 띠에 몰려 있어 이 값 하나로 병합을 정할 수는 없고, 그래서 이
    # 임계는 아무것도 막지 않는다 — 수를 남겨 후보 축 개정 여부를 판단하는 재료로만 쓴다.
    topic_collision_threshold: float
    # 출연 대조율 fail-safe 임계(글로서리 인물 등재 게이트) — materialize의 같은 이름 키와 같은
    # 정책을 각자 절에서 명시한다(절 소유 규율 — 값이 갈리면 두 게이트의 발동이 갈리는 것이
    # 보이는 자리도 이 두 키다).
    cast_match_ratio_min: float


def load_process_config(doc: dict[str, Any], profile: str) -> ProcessConfig:
    """활성 프로파일의 `[profiles.<p>.process]` 섹션에서 운영 파라미터를 로드·검증한다.

    결손·타입 위반·범위 위반 = 전부 `JobRejected`(코드 기본값 금지 — 빈 실행 금지). doc은
    `tomllib`로 파싱된 config 문서(`orchestration.config`와 같은 파일·같은 채널).
    """
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    if not isinstance(body, dict):
        raise JobRejected(f"프로파일 형식 오류: {profile!r}")
    section = body.get(PROCESS_SECTION)
    if not isinstance(section, dict):
        raise JobRejected(
            f"프로파일 {profile!r} [process] 섹션 결손(코드 기본값 금지 — 활성 프로파일이 명시해야 한다)"
        )

    return ProcessConfig(
        embedding_dimension=_require_positive_int(section, "embedding_dimension", profile),
        embedding_char_cap=_require_positive_int(section, "embedding_char_cap", profile),
        ko_name_coverage_threshold=_require_ratio(section, "ko_name_coverage_threshold", profile),
        person_deterministic_stage_threshold=_require_ratio(
            section, "person_deterministic_stage_threshold", profile
        ),
        recap_window_k=_require_positive_int(section, "recap_window_k", profile),
        rollup_interval_k=_require_positive_int(section, "rollup_interval_k", profile),
        sweep_min_episodes=_require_positive_int(section, "sweep_min_episodes", profile),
        sweep_min_frequency=_require_positive_int(section, "sweep_min_frequency", profile),
        season_summary_max_sentences=_require_positive_int(
            section, "season_summary_max_sentences", profile
        ),
        season_summary_max_chars=_require_positive_int(
            section, "season_summary_max_chars", profile
        ),
        # 재호출 0 = "검증만 하고 재시도 없음"이 유효한 운영 선택이라 양의 정수를 요구하지 않는다
        # (0을 거부하면 재시도를 끄는 축이 사라진다 — 그래도 코드 기본값은 없다).
        season_summary_retry_k=_require_non_negative_int(section, "season_summary_retry_k", profile),
        topic_collision_threshold=_require_ratio(section, "topic_collision_threshold", profile),
        cast_match_ratio_min=_require_ratio(section, "cast_match_ratio_min", profile),
    )


def _require_non_negative_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    if not isinstance(value, int) or isinstance(value, bool) or value < 0:
        raise JobRejected(f"프로파일 {profile!r} process.{key} 결손/무효(0 이상 정수 필요)")
    return value


def _require_positive_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    # bool은 int 서브타입이라 명시 배제(True/False를 파라미터로 오해석 방지).
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} process.{key} 결손/무효(양의 정수 필요)")
    return value


def _require_ratio(section: dict[str, Any], key: str, profile: str) -> float:
    value = section.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise JobRejected(f"프로파일 {profile!r} process.{key} 결손/무효(0~1 실수 필요)")
    if not 0.0 <= float(value) <= 1.0:
        raise JobRejected(f"프로파일 {profile!r} process.{key} 범위 위반(0~1)")
    return float(value)
