"""카드 ↔ 사실 대응 — 어드민 값 교정이 「이 카드」를 지목하는 축.

어드민 검수 화면이 보는 것은 뷰 한 장과 그 안의 카드들인데, 값 교정 명령은 대상 사실을 **접기
키**로 지목한다. 뷰 본문에는 접기 키가 없다 — 있을 수도 없다. FE 뷰 계약 10종이 전부 루트에
`additionalProperties: false`라 접기 키를 payload에 실으면 프로젝션 검증에서 격리되고, 실을 수
있다 해도 어드민 내부 식별자가 사용자 게시본까지 딸려 나간다.

그래서 대응을 **뷰 본문 밖에** 따로 낸다. 산식은 새로 만들 것이 없다: 조립이 사실 payload를
리스트 연결로 합치고(`merge_cores`) 그 순서를 회차 오름차순으로 고정하므로, 뷰 배열의 i번째
항목이 어느 사실에서 왔는지는 이미 결정적이다. 이 모듈은 그 대응을 **표시로 실어 병합을 통과시킨
뒤 걷어내는** 방식으로 뽑는다.

**왜 산술이 아니라 표시인가**: 병합 뒤에 블록별 노출 상한이 배열을 자른다(뒤쪽 N건만 남기기·최근
창 인물 선별·첫 등장 회차 정렬). 자르기 규칙이 블록마다 다르고 앞으로도 늘 것이라, 인덱스를
산술로 따라가면 상한 규칙이 하나 바뀔 때마다 이 모듈이 조용히 어긋난다. 표시는 잘리면 함께
잘리고 정렬되면 함께 움직인다 — 상한이 무엇을 어떻게 자르든 대응이 따라간다.

**표시는 이 모듈 밖으로 새지 않는다**: 조립 함수가 표시 → 병합 → 상한 → 수거·제거를 한 호출 안에서
끝낸다. 압축·번역·게이트·프로젝션은 이미 걷어낸 core를 본다.

**카드 한 장이 사실 여럿일 때**: 누적 블록의 카드는 같은 접기 키의 여러 회차 사실이 접힌 것이다
(인물 서술은 도입 회차 문단 + 뒤 회차 문단, 능력표 행은 회차마다 붙은 설명). 위 표시는 접힌 레코드
하나에 달리므로 그 카드를 최신 회차 사실로만 가리킨다 — 4화 문단이 틀렸는데 9화 사실을 고치게 된다.
그래서 접기 **전** 회차별 payload에 출처 목록(`SOURCES_KEY`)을 달아 fold와 같은 병합을 통과시키고,
병합이 항목을 합칠 때 목록을 잇는다. 수거된 출처는 그 카드가 **지금 보여 주는 값**을 낸 사실만
남긴다(보존 축이 잘라 낸 옛 문단의 사실을 고쳐도 화면은 그대로라, 고를 대상이 아니다).

출처는 뷰 행 밖 곁표에 산다(`materialized_view_card_source`) — 읽기 보조라 입력 해시·번역 원천
지문에 넣지 않는다. 넣으면 출처를 처음 싣는 배포 하나가 전 뷰를 다시 만들어 승인을 전부 닫는다.

**압축 카드는 대응을 내지 않는다**. 프로즈 3블록은 항목이 일정 수를 넘으면 LLM 압축 카드가 raw
항목 배열을 통째로 대체하는데, 그 카드 한 장은 회차 그룹 하나(사실 여럿)를 요약한 문장이다.
대상 사실을 고쳐도 다시 압축하기 전까지 화면 글자는 그대로라, 지목 대상으로 내면 「고쳤는데 안
바뀐다」가 된다. 압축된 배열은 비운다 — 그 블록은 블록 재생성으로 고친다.
"""

from __future__ import annotations

import copy
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from pipeline.extract.block_payload import payload_schema
from pipeline.extract.vocab import Block

if TYPE_CHECKING:
    from collections.abc import Callable, Iterator, Mapping, Sequence

# 병합을 통과시키려고 항목에 임시로 다는 표시. 언더스코어 두 개로 시작하는 이름은 어느 블록
# 계약에도 없다(전 계약이 `additionalProperties: false`라 충돌하면 검증이 먼저 터진다).
SOURCE_MARK = "__card_src__"
# 회차별 사실 출처 목록 — 표시와 같은 규약의 임시 키. 표시와 달리 병합이 **잇는다**(fold가 이 키를
# 안다): 같은 항목으로 합쳐진 사실들이 전부 그 카드의 출처다. 원소는 출처 장부(`source_payload`의
# `ledger`) 번호다 — 병합은 회차마다 앞 항목 전체를 깊은 복사하므로, 출처 본문을 실으면 그 복사가
# 회차 수의 제곱으로 불어난다.
SOURCES_KEY = "__card_sources__"

# 같은 내용이라 병합이 건너뛴 항목의 출처 번호 표시 — 그 사실은 병합 규칙으로 값을 내지 않고, 앞 항목과
# **같은 값을 함께 낸다**(한쪽만 고치면 두 항목이 갈라져 옛 값이 다른 카드로 남는다).
SAME_CONTENT = "same"


def same_content_token(token: Any) -> Any:
    """병합이 건너뛴 같은 내용 항목의 출처 번호 — 이미 표시된 번호는 그대로."""
    return token if isinstance(token, tuple) else (SAME_CONTENT, token)


# 필드 값이 병합에서 정해지는 방식 — 어느 출처가 그 값을 「내는가」를 가르는 축(`harvest`의 `field_rule`).
FIELD_JOIN = "join"  # 서술 — 회차 문단을 잇는다(남은 문단을 낸 사실 전부가 출처).
FIELD_FIRST = "first"  # 도입분이 이긴다(주제를 정하는 배열의 이름 축).
FIELD_LAST = "last"  # 최신이 이긴다(그 밖의 값).

# 어드민이 고칠 수 없는 내부 참조 필드 — 엔티티 신원이지 값이 아니다. 표시명을 고치는 것은
# 값 교정이 아니라 용어집 교정이고, 참조를 바꾸면 그 카드가 다른 인물의 것이 된다.
REF_FIELDS: frozenset[str] = frozenset({"entityId", "characterEntityId", "userEntityId"})


@dataclass(frozen=True)
class CardSource:
    """카드 한 장을 이룬 회차 사실 하나 — 원천 교정이 고칠 자리와 그 사실이 지금 보여 주는 값.

    `fold_key`가 카드 표지와 따로 있는 이유: 같은 카드로 접힌 사실들이 저장 키가 다를 수 있다(표기별로
    갈린 엔티티가 병합 간선으로 한 대표에 묶인 경우). 교정은 그 사실이 실린 체인의 저장 키로 찾는다.
    `fields`는 원어(영어) 값이다 — 사실은 원어로만 저장된다.
    """

    fold_key: str
    episode_ordinal: int
    fact_path: str
    fields: Mapping[str, str]

    def as_dict(self) -> dict[str, Any]:
        return {
            "fold_key": self.fold_key,
            "episode_ordinal": self.episode_ordinal,
            "fact_path": self.fact_path,
            "fields": dict(self.fields),
        }


@dataclass(frozen=True)
class CardTarget:
    """검수 화면 카드 한 장의 지목 정보.

    `view_path`는 뷰 payload 안 위치(화면이 렌더한 카드와 이 행을 짝짓는 축), `fact_path`는 그
    카드가 사실 payload 안에서 앉은 위치(교정이 실제로 덮을 자리)다. **둘이 다르다** — 병합이
    여러 사실의 배열을 이어 붙이므로 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다.
    """

    view_path: str
    fold_key: str
    fact_path: str
    episode_ordinal: int
    editable_fields: tuple[str, ...]
    # 회차 오름차순 출처 — 저장 형태(`as_dict`)·비교에 들어가지 않는다. 뷰 행 컬럼과 번역 원천
    # 스냅샷은 종전 모양 그대로이고, 출처는 곁표로만 영속한다(모듈 docstring).
    sources: tuple[CardSource, ...] = field(default=(), compare=False)

    def as_dict(self) -> dict[str, Any]:
        return {
            "view_path": self.view_path,
            "fold_key": self.fold_key,
            "fact_path": self.fact_path,
            "episode_ordinal": self.episode_ordinal,
            "editable_fields": list(self.editable_fields),
        }


def mark_payload(payload: Mapping[str, Any], *, fold_key: str, episode_ordinal: int) -> dict[str, Any]:
    """사실 payload 사본에 출처 표시를 단다 — 배열 안 객체 전부(중첩 포함).

    중첩까지 다는 이유는 카드가 최상위 배열 항목만이 아니기 때문이다. 인물 관계도의 관계선은
    인물 항목 안에 중첩돼 있어(`characters[].relations[]`) 관계 하나를 고치려면 그 깊이의 경로가
    필요하다. 표시가 없으면 그 자리는 영영 지목 불가다.
    """
    marked = copy.deepcopy(dict(payload))
    _mark_into(marked, fold_key=fold_key, episode_ordinal=episode_ordinal, path="")
    return marked


def source_payload(
    payload: Mapping[str, Any], *, fold_key: str, episode_ordinal: int, ledger: list[dict[str, Any]]
) -> dict[str, Any]:
    """회차 사실 payload 사본에 출처 목록을 단다 — 배열 안 객체 전부(중첩 포함), 목록 원소는 하나.

    fold 병합 **전**에 단다: 병합 뒤에는 항목이 어느 회차 사실의 몇 번째였는지가 사라진다. 병합이
    같은 항목을 합치면 목록이 이어져 원소가 늘어난다(`pipeline.materialize.fold`). 출처 본문은
    `ledger`에 쌓고 항목에는 그 번호만 단다 — 수거가 같은 장부로 되찾는다.
    """
    marked = copy.deepcopy(dict(payload))
    _source_into(marked, fold_key=fold_key, episode_ordinal=episode_ordinal, path="", ledger=ledger)
    return marked


def _source_into(
    node: Any, *, fold_key: str, episode_ordinal: int, path: str, ledger: list[dict[str, Any]]
) -> None:
    if isinstance(node, dict):
        for name, value in node.items():
            child = f"{path}.{name}" if path else name
            _source_into(
                value, fold_key=fold_key, episode_ordinal=episode_ordinal, path=child, ledger=ledger
            )
    elif isinstance(node, list):
        for index, item in enumerate(node):
            child = f"{path}.{index}"
            if isinstance(item, dict):
                _source_into(
                    item, fold_key=fold_key, episode_ordinal=episode_ordinal, path=child, ledger=ledger
                )
                # 값은 이 사실이 그 자리에 실은 문자열만 — 고칠 수 있는 것은 문자열 필드다(중첩 배열은
                # 그 원소가 따로 카드다). 하위 순회 **뒤에** 단다: 목록 자체가 배열이라 먼저 달면 순회가
                # 목록 원소까지 표시한다.
                ledger.append(
                    {
                        "fold_key": fold_key,
                        "episode_ordinal": episode_ordinal,
                        "fact_path": child,
                        "fields": {k: v for k, v in item.items() if isinstance(v, str)},
                    }
                )
                item[SOURCES_KEY] = [len(ledger) - 1]


def without_sources(node: Any) -> Any:
    """출처 목록을 걷어 낸 사본 — 출처를 단 병합이 실제 병합과 같은 모양인지 대조하는 축."""
    if isinstance(node, dict):
        return {k: without_sources(v) for k, v in node.items() if k != SOURCES_KEY}
    if isinstance(node, list):
        return [without_sources(item) for item in node]
    return node


def _mark_into(node: Any, *, fold_key: str, episode_ordinal: int, path: str) -> None:
    if isinstance(node, dict):
        for name, value in node.items():
            if name == SOURCES_KEY:
                continue  # 출처 목록은 카드가 아니다(그 원소에 표시를 달면 카드로 수거된다).
            child = f"{path}.{name}" if path else name
            _mark_into(value, fold_key=fold_key, episode_ordinal=episode_ordinal, path=child)
    elif isinstance(node, list):
        for index, item in enumerate(node):
            # 인덱스가 경로에 들어가야 중첩 항목까지 가리킬 수 있다(`characters.0.relations.1`).
            # 교정은 이 경로로 **실제 payload를 걸어 내려가므로** 인덱스가 빠지면 자리를 못 찾는다.
            child = f"{path}.{index}"
            if isinstance(item, dict):
                # 사실 안 위치는 **표시를 달 때** 확정된다(병합 뒤에는 이 인덱스를 복원할 수 없다).
                item[SOURCE_MARK] = {
                    "fold_key": fold_key,
                    "episode_ordinal": episode_ordinal,
                    "fact_path": child,
                }
            _mark_into(item, fold_key=fold_key, episode_ordinal=episode_ordinal, path=child)


def harvest(
    core: dict[str, Any],
    block: str,
    *,
    prefix: str = "",
    ledger: Sequence[Mapping[str, Any]] = (),
    field_rule: Callable[[str, str], str] | None = None,
) -> tuple[CardTarget, ...]:
    """표시를 수거해 카드 지목 목록으로 만들고 core에서 **제거**한다(제자리 수정).

    수거와 제거가 한 함수인 것은 분리하면 한쪽만 부르는 경로가 생기기 때문이다 — 제거를 빠뜨리면
    표시가 번역기·게이트·게시본까지 흘러간다. 출처 목록이 달려 있으면 `ledger`로 되찾아 카드에
    싣는다 — 어느 출처가 그 필드 값을 내는지는 `field_rule`(배열 이름, 필드) → `FIELD_*`가 정한다
    (병합 규칙의 소유가 fold라 호출자가 넘긴다 — 생략하면 전 필드를 서술처럼 본다).
    """
    targets: list[CardTarget] = []
    _harvest_into(
        core, block, path=prefix, out=targets, ledger=ledger, rule=field_rule or _join_rule, array=""
    )
    return tuple(targets)


def _join_rule(_array: str, _field: str) -> str:
    return FIELD_JOIN


def _harvest_into(
    node: Any,
    block: str,
    *,
    path: str,
    out: list[CardTarget],
    ledger: Sequence[Mapping[str, Any]],
    rule: Callable[[str, str], str],
    array: str,
) -> None:
    if isinstance(node, dict):
        for name, value in node.items():
            child = f"{path}.{name}" if path else name
            _harvest_into(value, block, path=child, out=out, ledger=ledger, rule=rule, array=name)
    elif isinstance(node, list):
        for index, item in enumerate(node):
            if not isinstance(item, dict):
                continue
            child = f"{path}.{index}"
            mark = item.pop(SOURCE_MARK, None)
            tokens = item.pop(SOURCES_KEY, None)
            if isinstance(mark, dict):
                # 스키마 조회는 인덱스를 무시한다(계약 유도가 배열에 마디를 안 더한다).
                fields = editable_fields(block, child, item)
                entries = [
                    (ledger[n], same)
                    for t in (tokens if isinstance(tokens, list) else ())
                    for n, same in (_token(t),)
                    if 0 <= n < len(ledger)
                ]
                out.append(
                    CardTarget(
                        view_path=child,
                        fold_key=str(mark.get("fold_key", "")),
                        fact_path=str(mark.get("fact_path", "")),
                        episode_ordinal=int(mark.get("episode_ordinal", 0)),
                        editable_fields=fields,
                        sources=_shown_sources(entries, item, fields, array=array, rule=rule),
                    )
                )
            _harvest_into(item, block, path=child, out=out, ledger=ledger, rule=rule, array=array)


def _token(token: Any) -> tuple[int, bool]:
    """출처 번호 → (장부 번호, 같은 내용 항목인가). 모양이 어긋나면 장부 밖 번호(-1)."""
    if isinstance(token, tuple) and len(token) == 2 and token[0] == SAME_CONTENT:
        token, same = token[1], True
    else:
        same = False
    return (token, same) if isinstance(token, int) else (-1, same)


def _shown_sources(
    entries: Sequence[tuple[Mapping[str, Any], bool]],
    item: Mapping[str, Any],
    fields: Sequence[str],
    *,
    array: str,
    rule: Callable[[str, str], str],
) -> tuple[CardSource, ...]:
    """카드가 **지금 보여 주는 값**을 낸 출처만 — 그 사실을 고치면 화면이 바뀌는 필드만 남긴다.

    필드마다 값을 내는 출처가 다르다(`FIELD_*`). 서술은 남은 문단을 낸 사실 전부다 — 보존 축이 잘라 낸
    옛 문단의 사실은 빠진다(포함 판정은 서술 잇기와 같은 축: 앞뒤 공백을 걷은 부분 문자열). 도입분이
    이기는 이름은 그 값을 처음 실은 사실 하나, 최신이 이기는 값은 그 필드를 마지막으로 실은 사실
    하나다 — 같은 값을 실었어도 다른 사실을 고치면 화면은 그대로라 고를 대상이 아니다.

    예외는 병합이 같은 내용이라 건너뛴 항목의 사실이다: 병합 규칙으로 값을 내지는 않지만 앞 항목과 같은
    값을 함께 낸다 — 한쪽만 고치면 두 항목이 갈라져 옛 값이 다른 카드로 남으므로 둘 다 출처다.
    """
    deciders: dict[str, set[int]] = {}
    for name in fields:
        current = item.get(name)
        if not isinstance(current, str):
            continue
        merged = [
            pos
            for pos, (entry, same) in enumerate(entries)
            if not same and name in (entry.get("fields") or {})
        ]
        carrying = [p for p in merged if entries[p][0]["fields"][name].strip()]
        mode = rule(array, name)
        if mode == FIELD_JOIN:
            chosen = carrying
        elif mode == FIELD_FIRST:
            chosen = carrying[:1]
        else:
            chosen = merged[-1:]
        chosen += [p for p, (_, same) in enumerate(entries) if same]
        for pos in chosen:
            value = (entries[pos][0].get("fields") or {}).get(name)
            if isinstance(value, str) and value.strip() and value.strip() in current:
                deciders.setdefault(name, set()).add(pos)
    out: list[CardSource] = []
    for pos, (entry, _same) in enumerate(entries):
        shown = {name: entry["fields"][name] for name, owners in deciders.items() if pos in owners}
        if not shown or not entry.get("fold_key"):
            continue
        out.append(
            CardSource(
                fold_key=str(entry["fold_key"]),
                episode_ordinal=int(entry.get("episode_ordinal") or 0),
                fact_path=str(entry.get("fact_path", "")),
                fields=shown,
            )
        )
    return tuple(sorted(out, key=lambda s: (s.episode_ordinal, s.fold_key, s.fact_path)))


def sources_rows(targets: Sequence[CardTarget]) -> list[dict[str, Any]]:
    """곁표 저장 형태 — 카드 좌표 4축 + 출처 배열. 출처가 없는 카드는 싣지 않는다(곁표 행 부재 = 미상)."""
    return [
        {
            "view_path": t.view_path,
            "fold_key": t.fold_key,
            "fact_path": t.fact_path,
            "episode_ordinal": t.episode_ordinal,
            "sources": [s.as_dict() for s in t.sources],
        }
        for t in sorted(targets, key=_sort_key)
        if t.sources
    ]


def remap_targets(
    targets: Sequence[CardTarget], moves: Mapping[str, str | None], *, prefix: str = ""
) -> tuple[CardTarget, ...]:
    """resolve가 항목을 떨어뜨린 뒤의 **게시본 좌표**로 카드 지목을 옮긴다 — 떨어진 항목의 카드는 버린다.

    수거는 resolve **앞** core에서 일어난다(표시는 게이트로 흘러가면 안 된다). 그런데 resolve는 출연
    게이트·미공개 이름·미노출 관계 대상으로 노드·관계선·능력표 행을 빼고, 빈자리를 뒤 항목이 채운다.
    옮기지 않으면 격리된 노드 하나 뒤의 카드가 전부 한 칸씩 이웃 노드를 가리킨다. `moves`는 resolve가
    적은 {옛 경로: 새 경로 | None}이고, 경로는 가장 긴 접두로 맞춘다 — 관계선 자리는 그 노드의 이동까지
    이미 담고 있고, 적히지 않은 깊이는 부모의 이동을 따른다. `prefix`는 레인 접두(오버레이)다 — 접두가
    다른 카드는 그대로 둔다.
    """
    if not moves:
        return tuple(targets)
    out: list[CardTarget] = []
    for target in targets:
        if not target.view_path.startswith(prefix):
            out.append(target)
            continue
        moved = _moved_path(target.view_path[len(prefix) :], moves)
        if moved is None:
            continue  # 게시본에 없는 항목 — 없는 카드를 가리키지 않는다.
        path = prefix + moved
        out.append(target if path == target.view_path else replace(target, view_path=path))
    return tuple(out)


def _moved_path(path: str, moves: Mapping[str, str | None]) -> str | None:
    parts = path.split(".")
    for cut in range(len(parts), 0, -1):
        head = ".".join(parts[:cut])
        if head in moves:
            new = moves[head]
            return None if new is None else ".".join([new, *parts[cut:]])
    return path


def strip_marks(node: Any) -> None:
    """표시만 걷어낸다(수거 없이) — 대응을 내지 않기로 한 자리의 뒤처리."""
    if isinstance(node, dict):
        node.pop(SOURCE_MARK, None)
        node.pop(SOURCES_KEY, None)
        for value in node.values():
            strip_marks(value)
    elif isinstance(node, list):
        for item in node:
            strip_marks(item)


def editable_fields(block: str, schema_path: str, item: Mapping[str, Any]) -> tuple[str, ...]:
    """그 카드에서 실제로 고칠 수 있는 필드 — **사실이 가진 키 ∩ 추출 어휘** − 참조 필드.

    사실이 가진 키에서 출발하는 이유는 교정이 그 payload를 얕게 덮기 때문이다. 계약 스키마에만
    있고 사실에는 없는 필드(민팅 때 참조로 치환된 이름 슬롯)를 목록에 실으면, 어드민이 고른 필드가
    아무것도 덮지 않고 새 키만 하나 늘어난다.

    추출 어휘와 교차시키는 이유는 그 반대다 — 코드가 채우는 필드(회차 좌표·좌표·색·링크 주소·열별
    카운트)는 사실에도 남아 있을 수 있지만 사람이 고칠 값이 아니다. 다음 물질화가 다시 덮는다.
    """
    props = _schema_properties(block, schema_path)
    if props is None:
        return ()
    return tuple(
        name
        for name in item
        if name in props and name not in REF_FIELDS and name != SOURCE_MARK
    )


def _schema_properties(block: str, schema_path: str) -> frozenset[str] | None:
    """유도된 delta payload 스키마에서 그 경로의 필드 집합. 경로가 없으면 None(지목 불가)."""
    try:
        schema = payload_schema(Block(block))
    except ValueError:
        return None
    node: Any = schema
    for name in _segments(schema_path):
        if not isinstance(node, dict):
            return None
        node = (node.get("properties") or {}).get(name)
        if node is None:
            return None
        # 배열은 경로에 마디를 더하지 않는다(계약 유도와 같은 규약 — `characters.relations.tag`).
        if node.get("type") == "array":
            node = node.get("items") or {}
    if not isinstance(node, dict):
        return None
    return frozenset((node.get("properties") or {}).keys())


def _segments(path: str) -> Iterator[str]:
    """점 경로에서 **이름 마디만** 낸다 — 숫자 마디(배열 인덱스)는 스키마 경로가 아니다."""
    for part in path.split("."):
        if part and not part.isdigit():
            yield part


def targets_payload(targets: Sequence[CardTarget]) -> list[dict[str, Any]]:
    """저장 형태(jsonb 배열) — 뷰 경로 오름차순으로 결정적 정렬."""
    return [t.as_dict() for t in sorted(targets, key=_sort_key)]


def targets_of(stored: Any) -> tuple[CardTarget, ...]:
    """저장 형태 → 지목 목록. 형태가 어긋난 원소는 버린다(옛 행은 이 열이 비어 있다)."""
    if not isinstance(stored, list):
        return ()
    out: list[CardTarget] = []
    for item in stored:
        if not isinstance(item, dict) or not item.get("fold_key"):
            continue
        fields = item.get("editable_fields")
        out.append(
            CardTarget(
                view_path=str(item.get("view_path", "")),
                fold_key=str(item["fold_key"]),
                fact_path=str(item.get("fact_path", "")),
                episode_ordinal=int(item.get("episode_ordinal") or 0),
                editable_fields=tuple(str(f) for f in fields) if isinstance(fields, list) else (),
            )
        )
    return tuple(out)


def _sort_key(target: CardTarget) -> tuple[Any, ...]:
    """뷰 경로를 마디로 갈라 정렬 — 숫자 마디는 수로 비교한다(문자열이면 10이 2보다 앞선다)."""
    return tuple(
        (0, int(part), "") if part.isdigit() else (1, 0, part) for part in target.view_path.split(".")
    )
