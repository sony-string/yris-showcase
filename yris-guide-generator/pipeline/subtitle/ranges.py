"""회차 스코프 산정 — 생성 구간 + 버퍼 k화(프런티어·버퍼 취급 D1 best-effort).

회차축 권위 = Fandom 통산화(episode_axis). 버퍼 범위 = min(구간 끝+k, 최대 방영 통산화) — 최대 방영
통산화가 버퍼 대상 유무 판정의 **단일 출처**. 매핑 fail-loud 차단·②′ 종료·격리율 모수는 **생성
구간 회차 한정**(버퍼 제외).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from orchestration.job import JobSpec

    from pipeline.subtitle.ports import EpisodeAxisPort


@dataclass(frozen=True)
class EpisodeScope:
    """잡의 회차 스코프 — 생성 구간·버퍼·프런티어 판정."""

    generation: tuple[int, ...]  # 생성 구간 방영 회차(②′ 종료·격리율 모수 · 매핑 차단 대상)
    buffer: tuple[int, ...]  # 버퍼 회차(derive만·검역 미래 증거 · 종료·격리율 모수 제외)
    buffer_target_absent: bool  # ⓐ 구간 끝 ≥ 최대 방영 통산화 = 진짜 프런티어(정합적 공백)
    gen_start: int
    gen_end: int
    max_aired: int | None


def compute_episode_scope(job: JobSpec, axis: EpisodeAxisPort, buffer_k: int) -> EpisodeScope:
    """생성 구간·버퍼 회차 집합을 산정한다(episode_axis 방영 통산화 기준).

    ⚠️ 증분 잡의 실효 생성 구간은 collect의 실제 계획에서 확정된다 — 이 노드는 `job.episode_range`
    (concrete)를 기준으로 하며, 증분 잡은 상류가 concrete 구간을 넣어야 한다(통합 접점 — 보고 사항).
    """
    aired = sorted(axis.aired_ordinals(job.anime_id))
    max_aired = axis.max_aired_ordinal(job.anime_id)

    rng = job.episode_range
    if rng.is_empty:
        # 신규 회차 0(명령 소화 전용 잡)은 공집합이다. 양끝 생략과 형태가 같아 구간 산술만 보면
        # 「전체」로 읽히는데, 그러면 명령 하나 소화하러 들어온 잡이 작품 전 회차의 자막을 파생하려
        # 든다(콜 예산·실효 범위 양쪽 위반).
        return EpisodeScope(
            generation=(), buffer=(), buffer_target_absent=True,
            gen_start=0, gen_end=0, max_aired=max_aired,
        )
    gen_start = rng.start if rng.start is not None else (aired[0] if aired else 1)
    req_end = rng.end if rng.end is not None else (max_aired if max_aired is not None else gen_start)
    gen_end = min(req_end, max_aired) if max_aired is not None else req_end

    generation = tuple(n for n in aired if gen_start <= n <= gen_end)

    # ⓐ 버퍼 대상 부재(구간 끝 ≥ 최대 방영 통산화 — 소스에 이후 회차 없음, 완결 무관) = 정합적 공백.
    buffer_target_absent = max_aired is None or gen_end >= max_aired
    if buffer_target_absent:
        buffer: tuple[int, ...] = ()
    else:
        buffer_upper = min(gen_end + buffer_k, max_aired)
        buffer = tuple(n for n in aired if gen_end < n <= buffer_upper)

    return EpisodeScope(
        generation=generation,
        buffer=buffer,
        buffer_target_absent=buffer_target_absent,
        gen_start=gen_start,
        gen_end=gen_end,
        max_aired=max_aired,
    )
