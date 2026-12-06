"""delta 버전 저장소 — append-only + 활성 포인터(1). 소유 테이블 `delta`.

**불변식**(1 — 스키마/권한 수준 강제, migrations `delta` DDL이 정본):
  - 재추출 = **새 버전 append + 활성 포인터 전환**. 과거 버전 내용(facts·version) 불변(수정·삭제
    금지 — wipe-and-rebuild 금지). InMemory 어댑터가 이를 파이썬에서 충실히 강제한다.
  - **버전 체인당 활성 포인터 정확히 1** — 체인 = (작품, 통산 회차, 블록). fold는 활성
    버전만 읽는다(superseded 제외).

포트(Protocol) + 어댑터(InMemory — 테스트). PostgresDeltaStore는 프로덕션 CodeGen(migrations DDL
기반). 이 슬라이스는 결정 경로를 InMemory 픽스처로 검증한다(상류 실행 결합 금지).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Protocol

from observability.trace import current_run_trace

from pipeline.extract.delta import DeltaVersion

if TYPE_CHECKING:
    from collections.abc import Sequence
    from uuid import UUID

    from pipeline.extract.delta import DeltaFact, LineCitation, SourceRef
    from pipeline.extract.vocab import Block, Lane

# 체인 키 = (작품, 통산 회차, 블록 값). 재추출이 이 체인에 새 버전을 append.
ChainKey = tuple[int, int, str]


class DeltaStore(Protocol):
    """delta 버전 저장소 포트 — append-only + 활성 포인터(델타는 추가 전용·과거 불변)."""

    def append_version(
        self,
        *,
        anime_id: int,
        episode_ordinal: int,
        block: Block,
        lane: Lane,
        filler_arc_id: str | None,
        facts: Sequence[DeltaFact],
        reasoning_citations: Sequence[LineCitation] = (),
        provenance: str = "extracted",
        source_ref: SourceRef | None = None,
        source_command_id: UUID | None = None,
    ) -> DeltaVersion:
        """새 버전을 append하고 활성 포인터를 전환한다(델타는 추가 전용·과거 불변). 과거 버전 불변. 새 버전
        반환. `source_ref`는 추출이 읽은 원천 판이다 — 추출 밖 append는 호출자가 활성 버전의 값을 넘긴다.
        `source_command_id`는 이 버전을 쌓는 원천 사실 명령이다 — 그 밖의 append는 넘기지 않는다
        (이어받지 않는다)."""
        ...

    def active_version(self, anime_id: int, episode_ordinal: int, block: Block) -> DeltaVersion | None:
        """체인의 활성 버전(fold 대상). 없으면 None."""
        ...

    def all_versions(
        self, anime_id: int, episode_ordinal: int, block: Block
    ) -> list[DeltaVersion]:
        """체인의 전 버전(append 순서 — 감사·불변 증거). 과거 버전 삭제/수정 0."""
        ...

    def active_episodes(self, anime_id: int, block: Block) -> list[int]:
        """활성 버전이 있는 통산 회차 목록(오름차순) — **작품 축**(잡 회차 범위 무관).

        추출 콜에 싣는 기존 주제 목록(known_topics)의 모수다. 잡 축(이번 잡의 회차 범위)으로
        세면 증분 잡이 앞선 회차의 주제를 보지 못해, 온보딩에서 접혔던 주제가 증분에서 새 키로
        갈라진다(같은 잡을 다시 돌리면 접히고 증분으로 돌리면 갈라지는 재현 갭).
        """
        ...

    def record_usage_marks(
        self, anime_id: int, episode_ordinal: int, block: Block, fold_keys: Sequence[str]
    ) -> None:
        """그 (회차×블록)의 사용 기록을 **통째로 교체**한다 — 「새 사실 없이 이번 회차에 쓰인 기존 키」.

        delta 체인과 별개의 표다: delta는 새 사실이 있을 때만 append되고 사용 기록은 사실이 아니라
        「나왔다」는 표시라, 체인에 빈 버전을 얹으면 fold·재물질화 장부가 헛돈다. 재추출은 보고를
        다시 내므로 교체가 멱등이다(빈 보고 = 기록 0건).
        """
        ...

    def usage_marks(self, anime_id: int, block: Block) -> dict[str, tuple[int, ...]]:
        """fold 키 → 사용 기록 회차(오름차순) — 작품 축 전량(물질화가 경계 이하로 자른다)."""
        ...


@dataclass
class InMemoryDeltaStore:
    """결정적 테스트 기판 — 추가 전용 불변식을 파이썬에서 충실히 강제(과거 버전 불변·활성 포인터 1)."""

    _versions: dict[ChainKey, list[DeltaVersion]] = field(default_factory=dict)
    _active: dict[ChainKey, int] = field(default_factory=dict)  # 체인 → 활성 버전 번호(정확히 1)
    _usage: dict[ChainKey, tuple[str, ...]] = field(default_factory=dict)  # (회차×블록) → 쓰인 키

    def append_version(
        self,
        *,
        anime_id: int,
        episode_ordinal: int,
        block: Block,
        lane: Lane,
        filler_arc_id: str | None,
        facts: Sequence[DeltaFact],
        reasoning_citations: Sequence[LineCitation] = (),
        provenance: str = "extracted",
        source_ref: SourceRef | None = None,
        source_command_id: UUID | None = None,
    ) -> DeltaVersion:
        key: ChainKey = (anime_id, episode_ordinal, block.value)
        chain = self._versions.setdefault(key, [])
        version = DeltaVersion(
            anime_id=anime_id,
            episode_ordinal=episode_ordinal,
            block=block,
            lane=lane,
            filler_arc_id=filler_arc_id,
            version=len(chain) + 1,  # 1-기반 append 번호(불변).
            facts=tuple(facts),
            provenance=provenance,
            reasoning_citations=tuple(reasoning_citations),
            # 쓰기 지점이 런 채널을 읽어 trace를 찍는다 — 추출 로직은 관측 id를 모른다.
            generated_trace_id=current_run_trace(),
            source_ref=source_ref,
            source_command_id=source_command_id,
        )
        chain.append(version)  # append-only — 과거 버전 건드리지 않음.
        self._active[key] = version.version  # 활성 포인터 전환(체인당 정확히 1).
        return version

    def active_version(
        self, anime_id: int, episode_ordinal: int, block: Block
    ) -> DeltaVersion | None:
        key: ChainKey = (anime_id, episode_ordinal, block.value)
        active_no = self._active.get(key)
        if active_no is None:
            return None
        return self._versions[key][active_no - 1]

    def all_versions(
        self, anime_id: int, episode_ordinal: int, block: Block
    ) -> list[DeltaVersion]:
        key: ChainKey = (anime_id, episode_ordinal, block.value)
        return list(self._versions.get(key, ()))

    def active_episodes(self, anime_id: int, block: Block) -> list[int]:
        return sorted(
            episode
            for (aid, episode, blk) in self._active
            if aid == anime_id and blk == block.value
        )

    def record_usage_marks(
        self, anime_id: int, episode_ordinal: int, block: Block, fold_keys: Sequence[str]
    ) -> None:
        key: ChainKey = (anime_id, episode_ordinal, block.value)
        keys = tuple(dict.fromkeys(k for k in fold_keys if k))
        if keys:
            self._usage[key] = keys
        else:
            self._usage.pop(key, None)

    def usage_marks(self, anime_id: int, block: Block) -> dict[str, tuple[int, ...]]:
        out: dict[str, list[int]] = {}
        for (aid, episode, blk), keys in self._usage.items():
            if aid != anime_id or blk != block.value:
                continue
            for fold_key in keys:
                out.setdefault(fold_key, []).append(episode)
        return {k: tuple(sorted(v)) for k, v in out.items()}
