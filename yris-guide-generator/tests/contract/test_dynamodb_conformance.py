"""`-m dynamodb` 적합성 — DynamoDB Local에 payload 무변환·멱등 PutItem이 성립하는지.

YRIS_TEST_DYNAMODB_ENDPOINT 미설정 시 skip. 결정적 검증은 InMemoryDynamoTarget이 대신하고(케이스
7·8·14·15·23), 이 테스트는 dev-environment "로컬은 DynamoDB Local"의 라이브 적합성 경로다.

**자기 격리**(-m pg 동형): 픽스처가 테이블을 스스로 생성·삭제한다. 키 스키마는 게시본 논리 계약
(키 제안 1안) 정합 — PK=`{anime}#{lang}#{N}`, SK=`{block}`. boto3는 더미 AWS 자격 증명
필요(AWS_ACCESS_KEY_ID/SECRET/REGION env).
"""

from __future__ import annotations

import os
from datetime import UTC, datetime

import pytest

pytestmark = pytest.mark.dynamodb

_ENDPOINT = os.environ.get("YRIS_TEST_DYNAMODB_ENDPOINT")
_TABLE = os.environ.get("YRIS_TEST_DYNAMODB_TABLE", "yris_guide_publish_test")
_REGION = os.environ.get("AWS_REGION", os.environ.get("AWS_DEFAULT_REGION", "ap-northeast-2"))


def _drop_table(client: object) -> None:
    try:
        client.delete_table(TableName=_TABLE)
        client.get_waiter("table_not_exists").wait(TableName=_TABLE)
    except client.exceptions.ResourceNotFoundException:
        pass


@pytest.fixture
def dynamo_table():
    if not _ENDPOINT:
        pytest.skip("YRIS_TEST_DYNAMODB_ENDPOINT 미설정 — DynamoDB Local 적합성 skip")
    boto3 = pytest.importorskip("boto3")
    client = boto3.client("dynamodb", endpoint_url=_ENDPOINT, region_name=_REGION)
    _drop_table(client)  # 자기 격리 — 잔존 테이블 제거 후 생성.
    client.create_table(
        TableName=_TABLE,
        KeySchema=[
            {"AttributeName": "pk", "KeyType": "HASH"},  # 1안: {anime}#{lang}#{N}
            {"AttributeName": "sk", "KeyType": "RANGE"},  # {block}
        ],
        AttributeDefinitions=[
            {"AttributeName": "pk", "AttributeType": "S"},
            {"AttributeName": "sk", "AttributeType": "S"},
        ],
        BillingMode="PAY_PER_REQUEST",
    )
    client.get_waiter("table_exists").wait(TableName=_TABLE)
    yield
    _drop_table(client)  # 테스트 종료 시 삭제.


def test_boto_target_putitem_is_idempotent_no_transform(dynamo_table: None) -> None:
    from contracts.promotion import BotoDynamoTarget, promotion_item
    from contracts.store import PromotionQueueRow, ViewKey

    target = BotoDynamoTarget(_TABLE, endpoint_url=_ENDPOINT, region=_REGION)
    row = PromotionQueueRow(
        anime_id=42, boundary_n=1, lang="ko", block_type="episode-summary",
        payload={"title": "1화", "body": "지금까지 공개된 내용"},  # 스포일러-세이프 필드만.
        input_hash="h1", approved_at=datetime(2026, 7, 22, tzinfo=UTC), is_succession=False,
    )
    item = promotion_item(row, at=datetime(2026, 7, 22, 12, tzinfo=UTC))  # 실 승격 아이템 경로.

    target.put_item(item)
    target.put_item(item)  # 멱등 — 같은 논리 키 덮어쓰기.

    got = target.get_view(ViewKey(42, 1, "ko", "episode-summary"))
    assert got is not None
    assert got["payload"] == {"title": "1화", "body": "지금까지 공개된 내용"}  # 무변환(payload 바이트 동형).
    assert got["content_version"] == "h1"  # 콘텐츠 버전 = 입력 해시.
    assert target.view_count() == 1  # 중복 0(2회 PutItem 덮어쓰기).
