"""[비공개] 자막 원천 어댑터. 외부 자막 원천 접근 구현이라 공개 저장소에서 제외했습니다.

파이프라인이 기대는 타입(소스 이름·오류·파일 메타데이터·페처 경계)과 어댑터의 공개 메서드 모양만 남겼습니다.
어댑터가 구현하는 포트는 `pipeline/subtitle/ports.py`의 `SubtitleSource`입니다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.subtitle.ports import EpisodeAxisPort, MappingCandidate, SubtitleDoc

SOURCE = "subs"


class SubsSourceError(Exception):
    """subs 소스 조회 실패(계약 ⓒ — 예외 승격, 빈 데이터 성공 금지)."""


@dataclass(frozen=True)
class RawEntryFile:
    """subs 엔트리의 자막 파일 메타데이터(링크·파일명만 — 바이트 아님, 원문 비저장 무저촉)."""

    entry: str
    file: str
    entry_url: str
    file_url: str
    revision: str = ""  # provenance{source, revision}의 revision(ⓑ)
    # 이 파일이 어느 시즌 항목에서 왔는가(None = 시즌 축 미상). 파일명의 회차 번호가 시즌 로컬인
    # 경우가 흔해, 출처 시즌을 잃으면 통산으로 옮길 근거가 사라진다.
    season: int | None = None


@runtime_checkable
class SubsFetcher(Protocol):
    """subs HTTP 경계(주입) — 실 API. 테스트는 페이크(외부 API 0). 에러는 예외 승격(ⓒ)."""

    def entry_files(self, anime_id: int) -> Sequence[RawEntryFile]:
        """엔트리 자막 파일 목록(메타데이터). 429/503 백오프 재시도 후 실패 = 예외."""
        ...

    def subtitle_lines(self, file_url: str) -> Sequence[str]:
        """자막 파일 줄 목록(전이 — 원문 비저장 ⓐ). 실패 = 예외."""
        ...


class SubsAdapter:
    """`SubtitleSource` 구현 — 자막 원천 어댑터. [비공개] 구현은 공개 저장소에서 제외했습니다."""

    def __init__(
        self, fetcher: SubsFetcher, *, axis: EpisodeAxisPort | None = None, enabled: bool = True
    ) -> None: ...

    @property
    def enabled(self) -> bool:
        """소스 활성 여부(끈 것과 소스가 비어 있는 것을 노드가 구별한다)."""
        ...

    def list_mappings(self, anime_id: int) -> list[MappingCandidate]:
        """(엔트리,파일)→통산화 매핑 후보 산출(ⓔ). 토글 오프면 빈 목록(정상 정지 ⓓ)."""
        ...

    def fetch_subtitle(self, anime_id: int, episode_ordinal: int) -> SubtitleDoc | None:
        """그 회차 자막. None = 자막 부재(무자막 폴백 대상). 원문 비저장(ⓐ)."""
        ...

    def fetch_subtitle_labeled(
        self, anime_id: int, episode_ordinal: int
    ) -> tuple[SubtitleDoc, str] | None:
        """`fetch_subtitle`과 같은 자막 + 그 파일 이름(메타데이터라 원문 비저장 무저촉)."""
        ...
