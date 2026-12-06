"""게시 승격·내림·철회 — v_promotion_queue 아웃박스 + 멱등 PutItem(at-least-once) + 작품 메타
아이템 + 게시본 삭제 채널.

게시 승격은 admin-api 승격 워커 소관이나(NFR-3 — 파이프라인은 DynamoDB 자격 증명 부재), 이 슬라이스는
그 계약의 **소유자**다: v_promotion_queue 아웃박스·published 마킹(쓰기 계약 ①)·게시 상한 재계산 규칙.
워커 절차 = 큐 폴링 → payload **무변환 복사** PutItem → published 마킹. 마킹 실패 시 큐 잔존 →
재감지 → 멱등 PutItem 재수행(at-least-once — 무변환 복사라 덮어쓰기 무해).

**PG published 마킹과 DynamoDB PutItem은 다른 스토어라 단일 트랜잭션 불가** → 아웃박스 + 멱등으로
at-least-once. 별도 브로커·아웃박스 테이블 불요(v_promotion_queue가 아웃박스 역할).

내림도 같은 사정이다: 뷰 전이·억제 장부는 PG가 커밋하고 게시본 제거는 이 모듈의 패스가 수행한다.
그래서 제거는 **멱등**이고(재수행 무해) 장부와 서빙이 어긋난 창은 정합 패스(`enforce_suppressions`)가
좁힌다 — 억제 장부가 참이고 서빙이 그것을 따라간다.

작품 등록 철회도 같은 모양이다(`run_withdrawal`·`enforce_withdrawal`): 철회 표시는 계약 표면이
커밋하고 게시본 전량 제거는 여기가 집행한다. 다른 점은 반경뿐이다 — 내림은 뷰 하나, 철회는 작품
전체이며 게시 상한도 함께 사라진다.

테스트 기판: `InMemoryDynamoTarget`(무변환·멱등·published-only·중복 0 검증 — dev-environment
"로컬은 DynamoDB Local"의 결정적 대역). `BotoDynamoTarget`은 DynamoDB Local 엔드포인트 대상 실
어댑터(선택 extra — 이 세션엔 boto3·엔드포인트 부재라 라이브 미검증, store_pg.py 선례 동형).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from decimal import Decimal
from typing import TYPE_CHECKING, Any, Protocol

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence
    from uuid import UUID

    from contracts.store import ContractStore, PromotionQueueRow, ViewKey

# 게시 스키마에 존재하면 안 되는 진단 필드(payload 무변환 복사가 이를 나르지 않음을 검증, 케이스 15).
# 물질화가 생산 시점에 배제하므로 publish는 재검증하지 않지만, 계약 회귀 방어로 목록을 둔다.
DIAGNOSTIC_FIELDS: frozenset[str] = frozenset(
    {"reasoning", "provenance", "coverage", "internal_slug", "cot", "diagnostics"}
)


def promotion_item(row: PromotionQueueRow, *, at: datetime) -> dict[str, Any]:
    """v_promotion_queue 행 → DynamoDB 아이템(4튜플 + payload 무변환 + 최소 메타).

    payload는 **무변환 복사** — 승격 시점 필터링 없음(생산 시점 분리, NFR-4). 물리 키(PK/SK)는
    합동 `[범위 밖]`이라 4튜플을 논리 키로 쓴다.
    """
    return {
        "anime_id": row.anime_id,
        "boundary_n": row.boundary_n,
        "lang": row.lang,
        "block_type": row.block_type,
        "payload": row.payload,  # 무변환 복사(같은 스포일러-세이프 필드)
        "content_version": row.input_hash,  # 콘텐츠 버전 = 입력 해시(멱등 PutItem 키 재료)
        "published_at": at,
    }


def anime_meta_item(anime_id: int, publish_ceiling_n: int | None) -> dict[str, Any]:
    """작품 메타 아이템 — 게시 상한 = 그 작품 published 뷰의 최대 N(이 슬라이스 소유).

    총 화수·완결 여부는 yris_core.anime 소비(승격 워커=admin-api 자기 접근, 2항)라 이 슬라이스
    산출 대상이 아니다 — 여기선 게시 상태가 값의 출처인 `publish_ceiling_n`만 산출한다.
    """
    return {"anime_id": anime_id, "kind": "anime_meta", "publish_ceiling_n": publish_ceiling_n}


class PromotionTarget(Protocol):
    """게시본 스토어(DynamoDB) 쓰기 포트. PutItem은 멱등(같은 논리 키 = 덮어쓰기·중복 0)."""

    def put_item(self, item: dict[str, Any]) -> None: ...

    def delete_view(self, key: ViewKey) -> None:
        """게시본 아이템 제거 — **멱등**(없는 키 삭제도 성공).

        이 표면이 서기 전에는 내림이 게시 표면에서 실효가 없었다: 뷰 행은 `hidden`이 되는데 서빙
        아이템은 그대로 남아 사용자에게 계속 나갔다. 멱등이라야 at-least-once 패스가 성립한다 —
        같은 키를 두 번 지우는 것이 실패가 되면 재수행이 곧 오류가 된다.
        """
        ...

    def get_view(self, key: ViewKey) -> dict[str, Any] | None: ...

    def view_count(self) -> int: ...


@dataclass
class InMemoryDynamoTarget:
    """DynamoDB 게시본의 결정적 대역 — 멱등 PutItem·published-only·중복 0(무변환 복사 검증)."""

    # 뷰 아이템: 4튜플 논리 키 → item(멱등 — 같은 키 재PutItem은 덮어쓰기).
    views: dict[tuple[int, int, str, str], dict[str, Any]] = field(default_factory=dict)
    # 작품 메타 아이템: anime_id → item(재계산형 값 — 멱등 덮어쓰기).
    meta: dict[int, dict[str, Any]] = field(default_factory=dict)
    put_calls: int = 0  # PutItem 호출 수(멱등 검증 — 중복 호출해도 아이템 수는 불변)
    delete_calls: int = 0  # DeleteItem 호출 수(멱등 검증 — 없는 키 삭제도 성공으로 계상)

    def put_item(self, item: dict[str, Any]) -> None:
        self.put_calls += 1
        if item.get("kind") == "anime_meta":
            self.meta[int(item["anime_id"])] = item
            return
        key = (
            int(item["anime_id"]),
            int(item["boundary_n"]),
            str(item["lang"]),
            str(item["block_type"]),
        )
        self.views[key] = item  # 덮어쓰기(멱등) — 중복 아이템 0.

    def delete_view(self, key: ViewKey) -> None:
        self.delete_calls += 1
        # 없는 키도 성공(멱등) — 내림 패스가 여러 번 돌거나 이미 지워진 뒤에 와도 오류가 아니다.
        self.views.pop((key.anime_id, key.boundary_n, key.lang, key.block_type), None)

    def get_view(self, key: ViewKey) -> dict[str, Any] | None:
        return self.views.get((key.anime_id, key.boundary_n, key.lang, key.block_type))

    def view_count(self) -> int:
        return len(self.views)


def _dynamo_view_pk(anime_id: int, lang: str, boundary_n: int) -> str:
    """게시본 물리 PK — 키 제안 1안(제안 지위, 합동 확정 대기): `{anime}#{lang}#{N}`."""
    return f"{anime_id}#{lang}#{boundary_n}"


_META_SK = "anime_meta"


def _to_dynamo(value: Any) -> Any:
    """DynamoDB 저장용 직렬화(저장 경계 — payload 스포일러-세이프 필드의 **의미 불변**).

    datetime→ISO 문자열, float→Decimal(DynamoDB number 요건 — resource가 float 거부). 문자열·int·
    구조는 그대로(무변환 복사 유지 — 게시 payload는 문자열/구조라 바이트 동형 round-trip).
    """
    if isinstance(value, datetime):
        return value.isoformat()
    if isinstance(value, float):
        return Decimal(str(value))
    if isinstance(value, dict):
        return {k: _to_dynamo(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [_to_dynamo(v) for v in value]
    return value


class BotoDynamoTarget:
    """DynamoDB Local(또는 실 DynamoDB) 대상 boto3 어댑터 — 선택 extra `dynamodb`.

    물리 키는 합동 `[범위 밖]`이라 ** 키 제안 1안**(PK=`{anime}#{lang}#{N}`, SK=`{block}`)을
    채택한다(합동 확정 시 `_dynamo_view_pk`만 교체). 작품 메타 아이템은 PK=`{anime}#meta`, SK=`anime_meta`.
    저장 시 datetime→ISO·float→Decimal 직렬화(DynamoDB 요건 — payload 의미 불변). 무변환 PutItem·멱등·
    중복 0은 `-m dynamodb`(엔드포인트 주입 시)로 라이브 검증(결정적 대역 = InMemoryDynamoTarget).
    """

    def __init__(
        self,
        table_name: str,
        *,
        endpoint_url: str | None = None,
        region: str = "ap-northeast-2",
    ) -> None:
        self._table_name = table_name
        self._endpoint_url = endpoint_url
        self._region = region
        self._table: Any = None

    def _resolve_table(self) -> Any:
        if self._table is None:
            import boto3  # 지연 import — optional dep(dynamodb extra).

            resource = boto3.resource(
                "dynamodb", endpoint_url=self._endpoint_url, region_name=self._region
            )
            self._table = resource.Table(self._table_name)
        return self._table

    def put_item(self, item: dict[str, Any]) -> None:
        # 물리 키(pk/sk)를 4튜플에서 파생(무변환 복사 = payload 불변, 키는 저장 계층 파생).
        stored = _to_dynamo(dict(item))
        if item.get("kind") == _META_SK:
            stored["pk"] = f"{item['anime_id']}#meta"
            stored["sk"] = _META_SK
        else:
            stored["pk"] = _dynamo_view_pk(item["anime_id"], item["lang"], item["boundary_n"])
            stored["sk"] = item["block_type"]
        self._resolve_table().put_item(Item=stored)

    def delete_view(self, key: ViewKey) -> None:
        # DynamoDB DeleteItem은 없는 키에도 성공을 돌려준다 — 멱등 계약이 저장소 의미론과 그대로
        # 맞물린다(존재 확인 후 삭제로 바꾸면 그 사이 창에서 경합이 생긴다).
        self._resolve_table().delete_item(
            Key={"pk": _dynamo_view_pk(key.anime_id, key.lang, key.boundary_n), "sk": key.block_type}
        )

    def get_view(self, key: ViewKey) -> dict[str, Any] | None:
        resp = self._resolve_table().get_item(
            Key={"pk": _dynamo_view_pk(key.anime_id, key.lang, key.boundary_n), "sk": key.block_type}
        )
        return resp.get("Item")

    def view_count(self) -> int:  # pragma: no cover - 라이브 전용(-m dynamodb 스캔)
        # 뷰 아이템만(작품 메타 SK='anime_meta' 제외).
        return self._resolve_table().scan(
            Select="COUNT",
            FilterExpression="#s <> :m",
            ExpressionAttributeNames={"#s": "sk"},
            ExpressionAttributeValues={":m": _META_SK},
        )["Count"]


@dataclass(frozen=True)
class PromotionOutcome:
    """승격 1회 결과 — PutItem 성공 여부·published 마킹 여부."""

    put: bool
    marked_published: bool


def promote_once(
    store: ContractStore,
    target: PromotionTarget,
    row: PromotionQueueRow,
    actor_name: str,
    *,
    at: datetime,
    mark: bool = True,
) -> PromotionOutcome:
    """뷰 1건 승격 — payload 무변환 PutItem 후(옵션) published 마킹.

    `mark=False`는 "PutItem 성공, published 마킹 전 중단"(케이스 8) 재현 — 뷰가 approved로 큐에 잔존.

    **억제 중인 뷰·철회된 작품은 아무것도 하지 않는다**(put=False). 큐가 이미 둘 다 거르지만 이
    함수는 큐를 거치지 않는 호출도 받으므로(행 하나를 직접 넘기는 경로) 게시 직전에 한 번 더
    대조한다 — 되돌리기의 실효가 걸린 자리라 마지막 관문을 큐 하나에만 두지 않는다.
    """
    from contracts.store import ViewKey

    key = ViewKey(row.anime_id, row.boundary_n, row.lang, row.block_type)
    if store.is_registration_withdrawn(row.anime_id) or store.is_view_suppressed(key.as_dict()):
        return PromotionOutcome(put=False, marked_published=False)
    target.put_item(promotion_item(row, at=at))
    if not mark:
        return PromotionOutcome(put=True, marked_published=False)
    result = store.promote_views([key.as_dict()], "published", actor_name, at=at)
    marked = key in result.transitioned
    return PromotionOutcome(put=True, marked_published=marked)


def run_promotion(
    store: ContractStore,
    target: PromotionTarget,
    actor_name: str,
    *,
    at: datetime,
    anime_id: int | None = None,
) -> list[ViewKey]:
    """승격 워커 1패스 — v_promotion_queue 전량을 무변환 PutItem + published 마킹 + 작품 메타 갱신.

    멱등: 이미 PutItem된 뷰를 재수행해도 덮어쓰기 무해·중복 0(at-least-once). 반환 = 이번
    패스에서 published로 마킹된 뷰 키.
    """
    promoted: list[ViewKey] = []
    affected_anime: set[int] = set()
    for row in store.promotion_queue(anime_id):
        outcome = promote_once(store, target, row, actor_name, at=at)
        if outcome.marked_published:
            from contracts.store import ViewKey

            promoted.append(ViewKey(row.anime_id, row.boundary_n, row.lang, row.block_type))
            affected_anime.add(row.anime_id)
    refresh_publish_ceilings(store, target, affected_anime)
    return promoted


def run_hide(
    store: ContractStore,
    target: PromotionTarget,
    view_keys: Sequence[dict[str, Any]],
    actor_name: str,
    *,
    at: datetime,
    reason: str | None = None,
) -> tuple[ViewKey, ...]:
    """soft-hide 1패스 — 내림 전이(+억제 장부) + 게시 상한 재계산 + 게시본 제거.

    게시 상한은 published 뷰의 최대 N이므로 **published 집합이 바뀌는 모든 경로**가 재계산을 불러야
    한다. 종전에는 승격 패스에만 그 호출이 있어, 내림 후에 아무도 승격되지 않으면 옛 상한이 그대로
    남았다 — 게시본은 사라졌는데 연속 게시 경계는 그 회차를 계속 가리키는 상태다. 내림을 이 함수로
    돌리면 전이와 재계산이 한 채널에 묶여 그 창이 생기지 않는다.

    아이템 제거가 여기 붙는 이유는 내림의 실효가 서빙에서 나기 때문이다 — 전이만으로는 게시본이
    그대로 나간다. 장부 기록은 전이가 이미 남겼다(쓰기 계약 ①).
    """
    result = store.promote_views(view_keys, "hidden", actor_name, reason, at=at)
    refresh_publish_ceilings(store, target, {k.anime_id for k in result.transitioned})
    delete_serving_items(target, result.transitioned)
    return result.transitioned


def run_soft_hide_rejection(
    store: ContractStore,
    target: PromotionTarget,
    view_keys: Sequence[dict[str, Any]],
    actor_name: str,
    *,
    target_key: dict[str, Any],
    reason: str | None = None,
    at: datetime,
) -> tuple[UUID, tuple[ViewKey, ...]]:
    """스포일러 반려 1패스 — 반려 명령 적재 + 내림 전이(단일 트랜잭션) + 상한 재계산 + 게시본 제거.

    `run_hide`와 나뉘는 이유는 진입점이 실제로 둘이기 때문이다: 검수 화면의 내림은 명령 없이 전이만
    하고, 스포일러 반려는 판정 기록(명령)과 전이가 한 트랜잭션이어야 한다. 재계산·제거는 두 경로 모두
    전이가 커밋된 **뒤**에 붙는다 — 롤백된 전이로 상한을 내리면 게시본이 있는데 경계가 사라지고,
    롤백된 전이로 아이템을 지우면 내림 판정 없이 게시본만 사라진다.
    """
    command_id, demoted = store.reject_views(
        view_keys, "soft_hide", actor_name, target_key=target_key, reason=reason, at=at
    )
    refresh_publish_ceilings(store, target, {k.anime_id for k in demoted})
    delete_serving_items(target, demoted)
    return command_id, demoted


def delete_serving_items(target: PromotionTarget, view_keys: Iterable[ViewKey]) -> None:
    """내림분의 게시본 제거(멱등).

    **상한 재계산 뒤에 온다.** 상한이 먼저 내려가면 그 회차는 서빙 범위 밖이 되므로 아이템이 잠깐
    남아 있어도 읽히지 않는다. 반대 순서면 상한이 아직 그 회차를 가리키는 창에서 블록 하나만 빠진
    가이드가 나간다 — 빈 자리가 사용자에게 보이는 편이 더 나쁘다.
    """
    for key in view_keys:
        target.delete_view(key)


def enforce_suppressions(
    store: ContractStore, target: PromotionTarget, anime_id: int
) -> tuple[ViewKey, ...]:
    """억제 장부 ↔ 게시본 정합 패스 — 억제 중인 뷰의 게시 아이템을 지운다(재계산형·멱등).

    이 패스가 필요한 이유는 내림의 진입점이 이 모듈만이 아니기 때문이다: 어드민은 계약 함수를 직접
    부르고(그 호출도 장부는 남긴다) 그 경로에는 게시본을 지울 손이 없다 — 파이프라인 역시 게시본
    자격 증명이 없다(상한 재계산이 승격 워커 몫인 것과 같은 사정). 승격 워커가 자기 주기에 이 패스를
    돌려 서빙을 장부에 수렴시킨다. 반환 = 이번 패스가 훑은 억제 뷰 키.
    """
    keys = store.suppressed_views(anime_id)
    delete_serving_items(target, keys)
    return keys


def run_withdrawal(
    store: ContractStore,
    target: PromotionTarget,
    anime_id: int,
    actor_name: str,
    *,
    at: datetime,
    reason: str | None = None,
) -> tuple[ViewKey, ...]:
    """작품 등록 철회 1패스 — 철회 표시 커밋 + 게시 상한 소멸 + 게시본 전량 제거.

    제거 대상은 **그 작품의 뷰 키 전량**이다. 지금 `published`인 것만 훑으면 재물질화로 draft에
    내려앉은 뷰의 게시본이 그대로 남는다(그 아이템은 서빙 중이다 — 내림 가드가 상태 이름이 아니라
    게시 시각을 보는 것과 같은 사정). 삭제는 멱등이라 게시본이 없던 뷰까지 훑어도 무해하고, 그
    관대함이 「무엇이 서빙에 남아 있었나」를 정확히 알아야 하는 부담을 없앤다.

    상한을 먼저 없애고 아이템을 지운다(`run_hide`와 같은 순서): 반대로 하면 상한이 아직 회차를
    가리키는 창에서 블록이 빠진 가이드가 나간다. 상한은 재계산이 아니라 **명시적으로 없앤다** —
    스테이징 뷰 행은 철회가 건드리지 않으므로 재계산식은 여전히 옛 경계를 돌려준다.

    스테이징 생성물은 그대로 남는다. 이 함수가 회수하는 것은 게시 표면뿐이다.
    """
    store.withdraw_onboarding_config(anime_id, reason, actor_name=actor_name, at=at)
    keys = _all_view_keys(store, anime_id)
    target.put_item(anime_meta_item(anime_id, None))
    delete_serving_items(target, keys)
    return keys


def enforce_withdrawal(
    store: ContractStore, target: PromotionTarget, anime_id: int
) -> tuple[ViewKey, ...]:
    """철회 ↔ 게시본 정합 패스 — 철회된 작품의 게시 아이템을 지운다(재계산형·멱등).

    억제 정합 패스(`enforce_suppressions`)와 같은 이유로 필요하다: 어드민은 계약 함수를 직접 부르고
    그 경로에는 게시본을 지울 손이 없다(파이프라인도 게시본 자격 증명이 없다). 승격 워커가 자기
    주기에 이 패스를 돌려 서빙을 계약 표면의 판정에 수렴시킨다.

    철회 상태가 아니면 아무것도 하지 않는다 — 이 패스는 「철회된 작품인가」 한 값으로 진입한다.
    """
    if not store.is_registration_withdrawn(anime_id):
        return ()
    keys = _all_view_keys(store, anime_id)
    target.put_item(anime_meta_item(anime_id, None))
    delete_serving_items(target, keys)
    return keys


def _all_view_keys(store: ContractStore, anime_id: int) -> tuple[ViewKey, ...]:
    """그 작품의 뷰 키 전량(상태 불문) — 철회 제거의 모수.

    검수 큐를 모수로 쓰는 이유는 그것이 「그 작품의 물질화 뷰 전체」의 계약 표면이기 때문이다
    (승격 큐는 approved만, 억제 장부는 내려진 것만 담는다).
    """
    from contracts.store import ViewKey

    return tuple(
        ViewKey(row.anime_id, row.boundary_n, row.lang, row.block_type)
        for row in store.review_queue(anime_id)
    )


def refresh_publish_ceilings(
    store: ContractStore, target: PromotionTarget, anime_ids: Iterable[int]
) -> None:
    """작품별 게시 상한 재계산 → 작품 메타 아이템 PutItem(멱등 덮어쓰기).

    승격·내림 패스 밖에서 published 집합이 움직이는 경로가 하나 더 있다: **재물질화**다(게시된 뷰가
    재생성되면 행은 draft로 내려앉는다). 파이프라인은 게시본 스토어 자격 증명이 없어 그 자리에서
    아이템을 갱신할 수 없으므로, 승격 워커가 자기 주기에 관리 대상 작품을 이 함수로 훑어 상한을
    실제 published 집합에 수렴시킨다. 재계산형 값이라 여러 번 불려도 무해하다.
    """
    for aid in sorted(set(anime_ids)):
        put_anime_meta(store, target, aid)


def put_anime_meta(store: ContractStore, target: PromotionTarget, anime_id: int) -> None:
    """작품 메타 아이템 갱신 — 게시 상한 = 그 작품 published 뷰의 최대 N 재계산(멱등 덮어쓰기).

    재계산 로직은 published 상태만 세므로 내려간 뷰·강등된 뷰는 자동 배제된다 — 상한이 올바로
    내려가려면 **재계산이 불리기만 하면 된다**. 그 호출 지점이 이 모듈의 패스 함수들
    (`run_promotion`·`run_hide`·`run_soft_hide_rejection`·`refresh_publish_ceilings`)이다.
    """
    ceiling = compute_publish_ceiling(store, anime_id)
    target.put_item(anime_meta_item(anime_id, ceiling))


def compute_publish_ceiling(store: ContractStore, anime_id: int) -> int | None:
    """게시 상한 = 그 작품 `published` 뷰의 최대 boundary_n(뷰 승격·soft-hide 반영 시 재계산).

    published 뷰가 없으면 None(게시 상한 없음). 게시 상태가 값의 출처라 이 슬라이스 소유.
    """
    return store.max_published_boundary(anime_id)
