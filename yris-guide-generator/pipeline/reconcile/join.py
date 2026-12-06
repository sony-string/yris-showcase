"""출연 목록 기반 자동 병합 — 같은 출연 인물로 **안전하게** 맞은 확신 인물 엔티티들을 하나로 잇는다.

추출은 위키가 쓴 표기를 그대로 민팅하므로 같은 인물이 회차마다 다른 표기로 갈린다(「Grisha Yeager」·
「Grisha Jaeger」, 짧은 이름 「Colt」와 전체 이름 「Colt Grice」, 이명 「Kenny the Ripper」와 본명
「Kenny Ackermann」). 갈린 채로 두면 관계도에 같은 초상의 노드가 둘 서고, 사실·관계가 표기별로 쪼개지며,
글로서리·이름 공개 회차를 행마다 따로 고쳐야 한다. 출연 목록은 「이 표기들은 이 한 사람」이라는
증언이라, 그 증언이 **강할 때만** 병합 간선을 낸다.

받는 근거(전부 결정적):
  - 대조 단계가 정확 매칭(본명·표기 변형 별칭)·유일 부분명·가족 성만 근사한 앵커 근사다. 이름 자리를
    근사한 앵커 근사는 목록에 없는 가족을 본인으로 붙인다(「Mitsuki Bakugou」→「Katsuki Bakugou」) —
    받지 않는다. 별칭 축(가면·정체)은 같은 사람이어도 공개 시점이 달라 자동으로 잇지 않는다.
  - 괄호 한정어 이름이 없다(「Ymir (the Founder)」처럼 다른 사람과 가르려고 붙인 표기일 수 있다).
  - 두 엔티티가 서로를 관계도 관계 대상으로 가리키지 않는다(서로 관계가 있으면 다른 사람이다).
  - 같은 레인(캐논·필러)에서 민팅된 엔티티끼리만 잇는다. 대표가 다른 레인이면 이쪽 레인의 추출이 대표를
    레인 밖으로 보고 매번 격리 id를 새로 민팅한다(레인 스코프 규칙).
대표는 **가장 먼저 공개된** 쪽이다(같으면 출연 목록 본명에 가까운 쪽, 그다음 id). 대표 id는 물질화의
사람 단위 키이자 이름 공개 회차 판정(하네스 안전 검사)의 기준 행이라, 늦게 공개되는 이름(성·본명)을
대표로 세우면 그 슬러그가 공개 전 회차의 판정 축에 앉는다. 간선은 대표 쪽으로만 낸다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.cast import (
    MATCH_PATH_ANCHORED_FAMILY,
    MATCH_PATH_EXACT,
    MATCH_PATH_PARTIAL,
    MATCH_REAL,
    CastIndex,
    is_confident_person_id,
    name_affinity,
    partial_is_given_name,
    registry_query_slugs,
)

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from registry.entity import EntityName
    from registry.identity import IdentityMap

    from pipeline.cast import CastMember

_SAFE_PATHS = frozenset({MATCH_PATH_EXACT, MATCH_PATH_PARTIAL, MATCH_PATH_ANCHORED_FAMILY})


@dataclass(frozen=True)
class JoinEdge:
    """자동 병합 간선 — 원천(대표가 아닌 쪽의 대표 id) → 대표."""

    source: str
    target: str
    member_ref: str  # 근거가 된 출연 인물


def cast_join_edges(
    *,
    names: Sequence[EntityName],
    identity: IdentityMap,
    members: Sequence[CastMember],
    related: Iterable[tuple[str, str]] = (),
    excluded: Iterable[str] = (),
    lanes: Mapping[str, str] | None = None,
) -> list[JoinEdge]:
    """같은 출연 인물로 안전하게 맞은 대표 엔티티 무리를 대표 하나로 잇는 간선.

    `names` = 작품의 전 이름 행(공개 회차 무관 — 병합은 정체 판단이지 노출 판단이 아니다; 노출은 이름마다
    제 공개 회차를 지킨다). `related` = 관계도 (주체, 관계 대상) 쌍(원본 id). `excluded` = 병합에서 뺄
    엔티티(비인물 분류·병합 잠금 — 그 엔티티가 속한 무리 전체가 빠진다). `lanes` = 엔티티 → 민팅 레인.
    """
    if not members:
        return []
    index = CastIndex.build(members)
    excluded_roots = {identity.canonical(e) for e in excluded}
    group_names: dict[str, list[EntityName]] = {}
    for name in names:
        if not is_confident_person_id(name.entity_id):
            continue
        root = identity.canonical(name.entity_id)
        if root in excluded_roots or not is_confident_person_id(root):
            continue
        group_names.setdefault(root, []).append(name)

    by_member: dict[tuple[str, str], list[str]] = {}
    member_of: dict[tuple[str, str], CastMember] = {}
    for root, rows in sorted(group_names.items()):
        if any("(" in row.display_name for row in rows):
            continue
        slugs: list[str] = []
        for eid in identity.members(root):
            id_slug = eid.split(":", 2)[2]
            if id_slug and id_slug not in slugs:
                slugs.append(id_slug)
        for row in rows:
            for slug in registry_query_slugs(row.display_name, index):
                if slug not in slugs:
                    slugs.append(slug)
        match = index.match_slugs(slugs)
        if match is None or match.kind != MATCH_REAL or match.path not in _SAFE_PATHS:
            continue
        if match.path == MATCH_PATH_PARTIAL and not _partial_is_given_name(rows, match.member):
            continue
        lane = (lanes or {}).get(root, "")
        by_member.setdefault((match.member.entity_ref, lane), []).append(root)
        member_of[(match.member.entity_ref, lane)] = match.member

    related_roots = {
        frozenset((identity.canonical(a), identity.canonical(b))) for a, b in related
    }
    edges: list[JoinEdge] = []
    for key, roots in sorted(by_member.items()):
        if len(roots) < 2:
            continue
        if any(frozenset((a, b)) in related_roots for a in roots for b in roots if a < b):
            continue  # 서로 관계로 이어진 엔티티 — 다른 사람이다(자동 병합하지 않는다).
        member = member_of[key]
        target = max(roots, key=lambda root: _root_rank(root, group_names[root], member))
        edges.extend(
            JoinEdge(source=root, target=target, member_ref=key[0])
            for root in roots
            if root != target
        )
    return edges


def _partial_is_given_name(rows: Sequence[EntityName], member: CastMember) -> bool:
    """부분명 매칭이 병합 근거가 되려면, 한 토큰 이름은 출연 목록 본명의 **첫 토큰**(이름 자리)이어야 한다.

    성씨 한 토큰(「Clover」·「Houzuki」)은 목록에 본인이 없을 때 같은 성의 가족에게 유일하게 걸린다 —
    병합은 두 사람의 카드를 합친다(교차 작품 모의에서 이 경로가 오병합의 대부분이었다). 판정은 초상
    우선순위와 같은 함수다(`pipeline.cast.partial_is_given_name`).
    """
    return partial_is_given_name((row.display_name for row in rows), member)


def _root_rank(
    root: str, rows: Sequence[EntityName], member: CastMember
) -> tuple[int, tuple[int, int], str]:
    """대표 우선순위 — 먼저 공개(회차 작을수록) → 본명 근접도 → id(결정적 동률 깨기)."""
    affinity = max(name_affinity(row.display_name, member) for row in rows)
    earliest = min(row.reveal_episode for row in rows)
    # max()로 고르므로 회차는 음수로, id는 사전순이 작은 쪽이 이기도록 뒤집은 키로 둔다.
    return -earliest, affinity, _reverse_key(root)


def _reverse_key(text: str) -> str:
    """사전순이 **작은** id가 이기도록 max()용 키로 뒤집는다."""
    return "".join(chr(0x10FFFF - ord(ch)) for ch in text)


def related_pairs(facts: Iterable[tuple[str, Mapping]]) -> list[tuple[str, str]]:
    """관계도 사실 (주체 fold 키, payload) → (주체, 관계 대상) 쌍."""
    pairs: list[tuple[str, str]] = []
    for subject, payload in facts:
        for character in payload.get("characters") or []:
            if not isinstance(character, dict):
                continue
            for relation in character.get("relations") or []:
                if isinstance(relation, dict) and isinstance(relation.get("characterEntityId"), str):
                    pairs.append((subject, relation["characterEntityId"]))
    return pairs
