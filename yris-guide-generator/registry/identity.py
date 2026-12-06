"""엔티티 정체성 지도 — `entity.merged_into` 병합 간선을 읽기 시점에 풀어 쓰는 단일 층.

같은 인물이 표기 차이로 여러 엔티티로 갈리면(「Grisha Yeager」·「Grisha Jaeger」, 「Colt」·「Colt
Grice」) 카드·글로서리 행·이름 공개 회차가 각자 따로 놀고, 관계도에 같은 초상의 노드가 둘 선다. 합치는
길은 데이터를 지우지 않는 방향이어야 한다 — 추출 사실(`delta_fact`)은 추가만 되는 표라 fold 키를 고쳐
쓸 수 없고, 이름 행을 옮기면 이름마다 다른 공개 회차가 한 행으로 뭉개진다(실측 사고: 병합이 원천 행을
지워 그 사실이 가리키는 id가 고아가 됐다). 그래서 병합은 **간선**(원천 → 대상)으로만 남기고, 읽는
쪽이 이 지도로 id를 대표(뿌리) id로 바꿔 읽는다. 간선을 지우면(`merged_into = NULL`) 그대로 되돌아간다.

순수 모듈이다(DB 무접근). 간선은 저장소가 주고, 이 모듈은 사슬을 풀고 순환을 거른다.
"""

from __future__ import annotations

import copy
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from registry.entity import EntityName

# payload가 다른 엔티티를 가리키는 필드 — 관계도 주체·관계 대상, 능력표 사용자. 추출이 이름을 이
# 필드의 id로 바꿔 넣고(`BLOCK_ENTITY_REFS`), fold·안전 검사·물질화가 같은 셋을 읽는다.
ENTITY_REF_FIELDS: tuple[str, ...] = ("entityId", "characterEntityId", "userEntityId")

# 사슬 깊이 상한 — DB 트리거와 같은 값. 넘으면 간선 전체를 없는 것으로 본다(엉뚱한 뿌리로 접지 않는다).
MAX_REDIRECT_DEPTH = 16


@dataclass(frozen=True)
class IdentityMap:
    """병합 간선을 푼 지도 — id → 대표 id, 대표 id → 구성원.

    간선이 없는 id는 자기 자신이 대표다. 순환·깊이 초과로 풀리지 않는 간선에 걸린 id는 `broken`에
    모이고 병합되지 않은 것으로 읽힌다 — 잘못 접는 것보다 갈린 채 두는 편이 되돌리기 쉽다.
    """

    roots: Mapping[str, str] = field(default_factory=dict)  # 병합된 id만(자기 자신 → 자신은 생략)
    broken: frozenset[str] = frozenset()

    def canonical(self, entity_id: str) -> str:
        return self.roots.get(entity_id, entity_id)

    def is_redirected(self, entity_id: str) -> bool:
        return entity_id in self.roots

    def members(self, root: str) -> tuple[str, ...]:
        """대표 id와 그리로 접히는 id 전부(대표가 맨 앞, 나머지는 정렬)."""
        return (root, *sorted(eid for eid, r in self.roots.items() if r == root))

    @property
    def edges_digest_items(self) -> tuple[tuple[str, str], ...]:
        """재실행 판정 축에 싣는 정렬된 (원천, 대표) 쌍 — 사슬을 푼 결과라 경로가 달라도 같은 값."""
        return tuple(sorted(self.roots.items()))

    def canonical_payload(self, payload: Any) -> Any:
        """payload 안의 엔티티 참조 필드를 대표 id로 바꾼 사본(원본 불변). 병합이 없으면 원본 그대로."""
        if not self.roots:
            return payload
        out = copy.deepcopy(payload)
        self._rewrite(out)
        return out

    def _rewrite(self, node: Any) -> None:
        if isinstance(node, dict):
            for key, value in node.items():
                if key in ENTITY_REF_FIELDS and isinstance(value, str):
                    node[key] = self.canonical(value)
                else:
                    self._rewrite(value)
        elif isinstance(node, list):
            for item in node:
                self._rewrite(item)


EMPTY_IDENTITY = IdentityMap()


def identity_from_edges(edges: Mapping[str, str | None]) -> IdentityMap:
    """(원천 → 대상) 간선에서 지도를 만든다 — 사슬은 끝까지 따라가고, 순환·깊이 초과는 버린다."""
    targets = {src: dst for src, dst in edges.items() if dst and dst != src}
    roots: dict[str, str] = {}
    broken: set[str] = set()
    for source in targets:
        seen = [source]
        current = source
        while current in targets:
            current = targets[current]
            if current in seen or len(seen) > MAX_REDIRECT_DEPTH:
                broken.update(seen)
                break
            seen.append(current)
        else:
            roots[source] = current
    for eid in broken:
        roots.pop(eid, None)
    # 깨진 간선을 거쳐 가던 id도 대표를 잃는다 — 깨진 id를 뿌리로 삼아 접지 않는다.
    roots = {src: dst for src, dst in roots.items() if dst not in broken}
    return IdentityMap(roots=roots, broken=frozenset(broken))


def canonical_ids(identity: IdentityMap, entity_ids: Iterable[str]) -> tuple[str, ...]:
    """id들을 대표 id로 바꿔 순서를 지키며 중복을 없앤다."""
    return tuple(dict.fromkeys(identity.canonical(e) for e in entity_ids))


def group_name_reveals(
    names: Sequence[EntityName],
    identity: IdentityMap,
    *,
    equivalents: Mapping[str, frozenset[str]] | None = None,
) -> dict[tuple[str, str], int | None]:
    """병합 무리 안에서 **같은 이름**을 가진 행들의 공개 회차를 한 값으로 맞춘다 — {(물리 id, 표시명): 회차}.

    같은 문자열은 한 번 공개되면 공개된 것이다. 늦게 공개된 구성원 행을 그대로 두면 이름 마스킹이
    행들의 합집합이라 먼저 공개된 이름이 늦은 행의 회차까지 가려진다(실측: 「Grisha Yeager」가 1화
    행과 48화 행으로 갈려 1~47화 본문 전부 [???]). 어느 값으로 맞추나:
      1. 본명·가면 표시가 있는 행이 있으면 그 행들의 가장 이른 회차 — 공개 시점을 사람이나 정합이
         확정한 행이다. 표시 없는 행(격리 엔티티·어드민 삽입 행)이 그보다 이른 회차를 들고 있어도
         그 값으로 앞당기지 않는다(정체 공개 시점을 병합이 앞당기는 경로 차단).
      2. 없으면 확신(비격리) 엔티티 행의 가장 이른 회차.
      3. 격리 엔티티끼리만이면 가장 늦은 회차(근거가 약한 쪽은 보수적으로).
    바뀌는 행만 돌려준다. 병합이 없거나 같은 이름이 한 행뿐이면 빈 사전.

    `equivalents`는 출연 목록이 증언하는 토큰 철자 쌍(「yeager」≡「jaeger」)이다. 무리 안에서 그 쌍으로만
    갈리는 이름도 같은 이름이다 — 위키 철자 「Grisha Jaeger」 행(3화)과 목록 철자 「Grisha Yeager」
    행(1화)이 따로 읽혀, 두 행의 한국어 표기가 같은 「그리샤 예거」인데 늦은 행의 가림이 1~2화 한국어
    뷰의 그리샤를 가렸다. 편집거리로 못 잇는 쌍이라 목록 증언이 있을 때만 잇는다.
    """
    if not identity.roots:
        return {}
    clusters: dict[tuple[str, str], list[EntityName]] = {}
    for name in names:
        root = identity.canonical(name.entity_id)
        clusters.setdefault((root, _same_name_key(name.display_name, equivalents)), []).append(name)
    out: dict[tuple[str, str], int | None] = {}
    for rows in clusters.values():
        if len({row.entity_id for row in rows}) < 2:
            continue
        stamped = [row for row in rows if row.is_real_name or row.mask_of]
        confident = [row for row in rows if ":iso:" not in row.entity_id]
        if stamped:
            value = _earliest(stamped)
        elif confident:
            value = _earliest(confident)
        else:
            known = [row.reveal_episode for row in rows if row.reveal_episode is not None]
            value = max(known) if len(known) == len(rows) else None
        for row in rows:
            if row.reveal_episode != value:
                out[(row.entity_id, row.display_name)] = value
    return out


def _same_name_key(display_name: str, equivalents: Mapping[str, frozenset[str]] | None) -> str:
    """같은 이름 판정 키 — 목록이 증언한 철자 쌍이 걸린 이름만 그 토큰을 대표 철자로 접는다.

    쌍이 걸리지 않은 이름은 종전 키(`display_name_key`) 그대로라, 목록 증언이 없는 작품·이름의 무리
    판정은 한 글자도 바뀌지 않는다.
    """
    from pipeline.cast import fold_variant_slug, match_slug

    from registry.entity import display_name_key

    if equivalents:
        tokens = [t for t in fold_variant_slug(match_slug(display_name)).split("-") if t]
        if any(token in equivalents for token in tokens):
            return " ".join(min(_spellings(token, equivalents)) for token in tokens)
    return display_name_key(display_name)


def _spellings(token: str, equivalents: Mapping[str, frozenset[str]]) -> set[str]:
    """토큰과 철자 쌍으로 이어지는 철자 전부 — 쌍 목록은 닫혀 있지 않다(yeager≡jaeger·yeager≡jager가
    있어도 jaeger≡jager는 없다). 어느 철자에서 출발해도 같은 대표가 나오게 이어진 전부를 모은다."""
    found, stack = {token}, [token]
    while stack:
        for other in equivalents.get(stack.pop(), ()):
            if other not in found:
                found.add(other)
                stack.append(other)
    return found


def _earliest(rows: Sequence[EntityName]) -> int | None:
    known = [row.reveal_episode for row in rows if row.reveal_episode is not None]
    return min(known) if known else None


def crosses_mask_link(
    names: Iterable[EntityName], identity: IdentityMap, source_id: str, target_id: str
) -> bool:
    """두 무리(원천 쪽·대상 쪽) 사이에 가면↔본명 링크(`mask_of`)가 있는가 — 있으면 병합 금지.

    병합은 시점 없는 정적 간선이다. 가면 엔티티를 본명 엔티티에 접으면 본명 인물의 이른 카드·얼굴·
    관계가 가면 노드에 모여 정체 공개 전에 드러난다(「Female Titan」 노드에 애니의 훈련병 시절 관계와
    얼굴). 가면과 본명은 공개 시점이 다른 두 이름이라 병합이 아니라 링크로만 잇는다.
    """
    source_group = set(identity.members(identity.canonical(source_id))) | {source_id}
    target_group = set(identity.members(identity.canonical(target_id))) | {target_id}
    for name in names:
        if not name.mask_of:
            continue
        if (name.entity_id in source_group and name.mask_of in target_group) or (
            name.entity_id in target_group and name.mask_of in source_group
        ):
            return True
    return False
