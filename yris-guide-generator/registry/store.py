"""엔티티/이름 저장소 — 소유 테이블 `entity`·`entity_name`. 소유·쓰기는 extract(모든 fold 키는 레지스트리
경유).

포트(Protocol) + InMemory 어댑터(결정적 테스트). 추출 노드가 민팅한 신규 엔티티를 등록하고, 정합
노드가 병합 간선·reveal 하향·이름 분류를 반영한다(병합은 행을 지우지 않는 간선 — `registry.identity`).
**레지스트리 스냅샷(모든 fold 키는 레지스트리 경유)은 이 상태에서 산출**한다(직전 추출 상태 주입 —
회차 진행에 따라 성장). entity_name은 boundary-versioned(이름·이미지는 회차 경계 버전드).

⚠️ 순수 도메인 상태(DB 무접근 InMemory). 프로덕션 PG 어댑터는 CodeGen(migrations DDL 기반).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Protocol

from registry.entity import EntityName, EntityRecord, split_entity_id
from registry.identity import (
    MAX_REDIRECT_DEPTH,
    IdentityMap,
    crosses_mask_link,
    identity_from_edges,
)
from registry.snapshot import RegistrySnapshot


class RegistryStore(Protocol):
    """엔티티·이름 저장소 포트."""

    def upsert_entity(self, record: EntityRecord) -> None:
        """엔티티 등록/갱신(민팅 신규분·정합 교정분). entity_id 키."""
        ...

    def get_entity(self, entity_id: str) -> EntityRecord | None: ...

    def all_entities(self, anime_id: int) -> list[EntityRecord]:
        """작품 전 엔티티(정합 병합 후보 모수 — 격리 ID 포함)."""
        ...

    def snapshot(self, anime_id: int) -> RegistrySnapshot:
        """현재 상태의 레지스트리 스냅샷(주입 재료)."""
        ...

    def upsert_name(self, name: EntityName) -> None:
        """boundary-versioned 표시명 등록/갱신(reveal 하향 반영 포함)."""
        ...

    def names_of(self, entity_id: str) -> list[EntityName]: ...

    def all_names(self, anime_id: int) -> list[EntityName]:
        """작품 전 이름(정합 reveal 하향 모수)."""
        ...

    def insert_name_if_absent(self, name: EntityName) -> None:
        """추출의 이름 등록 — 이미 있으면 건드리지 않는다(재추출이 공개 회차·본명 표시를 되돌리지 않게)."""
        ...

    def redirects(self, anime_id: int) -> dict[str, str]:
        """병합 간선 {원천 → 대상}(`entity.merged_into`). 사슬은 풀지 않은 원본이다."""
        ...

    def identity(self, anime_id: int) -> IdentityMap:
        """간선을 푼 정체성 지도 — 읽는 쪽이 id를 대표 id로 바꾸는 단일 재료."""
        ...

    def set_redirect(self, source_id: str, target_id: str, *, origin: str) -> bool:
        """병합 간선을 적는다 — 이미 간선이 있거나 잠긴 행이면 아무것도 하지 않고 False.

        원천 행·이름 행은 지우지 않는다. 대상은 같은 작품·같은 종류여야 하고 순환을 만들면 안 된다.
        """
        ...

    def admin_merge(self, source_id: str, target_id: str) -> bool:
        """어드민 묶기 — 기존 간선·잠금과 무관하게 간선을 고쳐 쓰고 잠근다(`merge_origin = 'admin'`).

        `set_redirect`(정합용)는 「간선 없음·잠금 없음」에서만 쓰므로 이 용도에 못 쓴다. 순환·종류·작품·
        가면↔본명 위반이면 아무것도 하지 않고 False(DB 트리거도 막는다).
        """
        ...

    def admin_unmerge(self, source_id: str) -> bool:
        """어드민 풀기 — 간선을 지우고 잠근다(다음 정합이 다시 묶지 않는다). 엔티티가 없으면 False."""
        ...

    def cast_designations(self, anime_id: int) -> dict[str, str]:
        """사람이 정한 출연 목록 짝 {entity_id → AniList 캐릭터 번호 | 'none'}(`entity.cast_designation`)."""
        ...

    def set_cast_designation(self, entity_id: str, value: str | None) -> bool:
        """출연 목록 짝을 적거나(None = 지운다) — 인물 엔티티가 없으면 False."""
        ...

    def splits(self, anime_id: int) -> dict[str, tuple[int, str]]:
        """회차 기준 나누기 규칙 {나눌 엔티티 → (기준 회차, 새 인물)}(`entity_split` — FDH-355)."""
        ...

    def split_entity(self, entity_id: str, from_episode: int) -> str | None:
        """나누기 — 새 인물(`split_entity_id`)을 세워(있으면 간선을 비우고) 잠그고, 나눌 엔티티의 이름 행을
        공개 회차를 기준 회차 이상으로 올려 복사하고(가면 링크는 빼고) 규칙을 적는다. 새 인물 id를 돌려준다.

        같은 규칙이 이미 있으면 그 id(재소화), 엔티티가 없거나 다른 규칙이 있으면 None.
        """
        ...

    def unsplit(self, entity_id: str) -> bool:
        """나누기 해제 — 규칙을 지우고 새 인물을 나눌 엔티티로 어드민 묶기 한다(나뉜 동안 쌓인 사실이 그
        무리로 돌아간다). 규칙이 없으면 참(재소화), 묶기가 거부되면 아무것도 바꾸지 않고 거짓."""
        ...

    def locked_entities(self, anime_id: int) -> frozenset[str]:
        """병합 잠금 엔티티(`entity.merge_locked`) — 어드민이 되돌렸거나 고정한 병합(정합이 안 건드린다)."""
        ...

    def name_classes(self, anime_id: int) -> dict[str, tuple[str, str]]:
        """이름 분류 {entity_id → (분류, 출처)} — 분류가 적힌 엔티티만."""
        ...

    def set_name_class(self, entity_id: str, name_class: str | None) -> bool:
        """정합의 이름 분류 기록 — 어드민이 적은 분류는 덮지 않는다(False)."""
        ...


@dataclass
class InMemoryRegistryStore:
    """결정적 테스트 기판 — 엔티티·이름 상태를 파이썬에서 보유."""

    _entities: dict[str, EntityRecord] = field(default_factory=dict)
    # (entity_id, display_name) → EntityName (같은 엔티티의 여러 표시명·버전).
    _names: dict[tuple[str, str], EntityName] = field(default_factory=dict)
    # 원천 → (대상, 출처) — `entity.merged_into`·`merge_origin` 대역.
    _redirects: dict[str, tuple[str, str]] = field(default_factory=dict)
    locked: set[str] = field(default_factory=set)
    # entity_id → (분류, 출처) — `entity.name_class`·`name_class_origin` 대역.
    _classes: dict[str, tuple[str, str]] = field(default_factory=dict)
    # entity_id → AniList 캐릭터 번호 | 'none' — `entity.cast_designation` 대역.
    _designations: dict[str, str] = field(default_factory=dict)
    # 나눌 엔티티 → (기준 회차, 새 인물) — `entity_split` 대역.
    _splits: dict[str, tuple[int, str]] = field(default_factory=dict)

    def upsert_entity(self, record: EntityRecord) -> None:
        self._entities[record.entity_id] = record

    def get_entity(self, entity_id: str) -> EntityRecord | None:
        return self._entities.get(entity_id)

    def all_entities(self, anime_id: int) -> list[EntityRecord]:
        return [r for r in self._entities.values() if r.anime_id == anime_id]

    def snapshot(self, anime_id: int) -> RegistrySnapshot:
        entities = {eid: r for eid, r in self._entities.items() if r.anime_id == anime_id}
        return RegistrySnapshot(
            anime_id=anime_id, entities=entities, identity=self.identity(anime_id)
        )

    def upsert_name(self, name: EntityName) -> None:
        self._names[(name.entity_id, name.display_name)] = name

    def names_of(self, entity_id: str) -> list[EntityName]:
        return [n for (eid, _), n in self._names.items() if eid == entity_id]

    def all_names(self, anime_id: int) -> list[EntityName]:
        ids = {r.entity_id for r in self._entities.values() if r.anime_id == anime_id}
        return [n for (eid, _), n in self._names.items() if eid in ids]

    def insert_name_if_absent(self, name: EntityName) -> None:
        self._names.setdefault((name.entity_id, name.display_name), name)

    def redirects(self, anime_id: int) -> dict[str, str]:
        return {
            src: dst
            for src, (dst, _origin) in self._redirects.items()
            if src in self._entities and self._entities[src].anime_id == anime_id
        }

    def identity(self, anime_id: int) -> IdentityMap:
        return identity_from_edges(self.redirects(anime_id))

    def set_redirect(self, source_id: str, target_id: str, *, origin: str) -> bool:
        source, target = self._entities.get(source_id), self._entities.get(target_id)
        if (
            source is None
            or target is None
            or source_id == target_id
            or source.anime_id != target.anime_id
            or source.kind is not target.kind
            or source_id in self._redirects
            or source_id in self.locked
        ):
            return False
        # 순환 금지 — 대상에서 사슬을 따라가다 원천을 만나면 거절(DB 트리거와 같은 판정).
        cursor, depth = target_id, 0
        while cursor is not None:
            if cursor == source_id or depth > MAX_REDIRECT_DEPTH:
                return False
            cursor = self._redirects.get(cursor, (None, None))[0]
            depth += 1
        if crosses_mask_link(
            self.all_names(source.anime_id), self.identity(source.anime_id), source_id, target_id
        ):
            return False  # 가면↔본명 무리는 병합하지 않는다(DB 트리거와 같은 판정).
        self._redirects[source_id] = (target_id, origin)
        return True

    def admin_merge(self, source_id: str, target_id: str) -> bool:
        source, target = self._entities.get(source_id), self._entities.get(target_id)
        if (
            source is None
            or target is None
            or source_id == target_id
            or source.anime_id != target.anime_id
            or source.kind is not target.kind
        ):
            return False
        # 지금 간선은 빼고 판정한다 — 어드민 묶기는 그 간선을 고쳐 쓴다(DB 트리거와 같은 판정).
        edges = {src: dst for src, (dst, _o) in self._redirects.items() if src != source_id}
        cursor, depth = target_id, 0
        while cursor is not None:
            if cursor == source_id or depth > MAX_REDIRECT_DEPTH:
                return False
            cursor, depth = edges.get(cursor), depth + 1
        if crosses_mask_link(
            self.all_names(source.anime_id), identity_from_edges(edges), source_id, target_id
        ):
            return False
        self._redirects[source_id] = (target_id, "admin")
        self.locked.add(source_id)
        return True

    def admin_unmerge(self, source_id: str) -> bool:
        if source_id not in self._entities:
            return False
        self.clear_redirect(source_id, lock=True)
        return True

    def cast_designations(self, anime_id: int) -> dict[str, str]:
        return {
            eid: value
            for eid, value in self._designations.items()
            if eid in self._entities and self._entities[eid].anime_id == anime_id
        }

    def set_cast_designation(self, entity_id: str, value: str | None) -> bool:
        if entity_id not in self._entities:
            return False
        if value is None:
            self._designations.pop(entity_id, None)
        else:
            self._designations[entity_id] = value
        return True

    def splits(self, anime_id: int) -> dict[str, tuple[int, str]]:
        return {
            eid: rule
            for eid, rule in self._splits.items()
            if eid in self._entities and self._entities[eid].anime_id == anime_id
        }

    def split_entity(self, entity_id: str, from_episode: int) -> str | None:
        source = self._entities.get(entity_id)
        if source is None:
            return None
        new_id = split_entity_id(entity_id, from_episode)
        rule = self._splits.get(entity_id)
        if rule is not None:
            return new_id if rule == (from_episode, new_id) else None
        self._entities.setdefault(
            new_id,
            EntityRecord(
                entity_id=new_id,
                kind=source.kind,
                anime_id=source.anime_id,
                origin_lane=source.origin_lane,
                origin_filler_arc_id=source.origin_filler_arc_id,
            ),
        )
        self.clear_redirect(new_id, lock=True)
        for name in self.names_of(entity_id):
            self.insert_name_if_absent(
                EntityName(
                    entity_id=new_id,
                    display_name=name.display_name,
                    reveal_episode=max(name.reveal_episode, from_episode),
                    is_real_name=name.is_real_name,
                )
            )
        self._splits[entity_id] = (from_episode, new_id)
        return new_id

    def unsplit(self, entity_id: str) -> bool:
        rule = self._splits.get(entity_id)
        if rule is None:
            return True
        if not self.admin_merge(rule[1], entity_id):
            return False
        del self._splits[entity_id]
        return True

    def clear_redirect(self, source_id: str, *, lock: bool = True) -> None:
        """간선을 지운다(어드민 되돌리기 대역) — 잠그면 다음 정합이 같은 간선을 다시 만들지 않는다."""
        self._redirects.pop(source_id, None)
        if lock:
            self.locked.add(source_id)

    def locked_entities(self, anime_id: int) -> frozenset[str]:
        return frozenset(
            eid
            for eid in self.locked
            if eid in self._entities and self._entities[eid].anime_id == anime_id
        )

    def name_classes(self, anime_id: int) -> dict[str, tuple[str, str]]:
        return {
            eid: value
            for eid, value in self._classes.items()
            if eid in self._entities and self._entities[eid].anime_id == anime_id
        }

    def set_name_class(self, entity_id: str, name_class: str | None) -> bool:
        current = self._classes.get(entity_id)
        if current is not None and current[1] == "admin":
            return False
        if name_class is None:
            self._classes.pop(entity_id, None)
        else:
            self._classes[entity_id] = (name_class, "reconcile")
        return True

    def set_admin_name_class(self, entity_id: str, name_class: str) -> None:
        """어드민 SQL 교정 대역(테스트용)."""
        self._classes[entity_id] = (name_class, "admin")
