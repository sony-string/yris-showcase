package com.yris.core.support;

import java.util.HashMap;
import java.util.Map;
import software.amazon.awssdk.enhanced.dynamodb.document.EnhancedDocument;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * 가이드 게시본 시딩 (FDH-116) — 아이템 형태의 정본은 ARCH-FDH-7 §4.1 · ARCH-FDH-9 §4.4다.
 *
 * <p>어드민 게시 경로(admin-api)가 아직 없어 테스트가 직접 심는다 — 뷰 아이템: {@code PK={animeId}#{lang}#{N}} · {@code
 * SK={blockType}} · {@code payload}(Map — {@code {view, fillerOverlay?}}). 작품 메타 아이템: {@code
 * PK={animeId}#meta} · {@code SK=meta} · {@code publishedCeiling}(통산 N).
 */
public final class GuideViewTestData {

  private final DynamoDbAsyncClient dynamoDb;
  private final String tableName;

  public GuideViewTestData(DynamoDbAsyncClient dynamoDb, String tableName) {
    this.dynamoDb = dynamoDb;
    this.tableName = tableName;
  }

  /** 테이블 전량 삭제 — 컨테이너가 JVM 공유라 클래스 간 상태가 남는다(testing.md와 같은 이유). */
  public void clean() {
    var scanned =
        dynamoDb
            .scan(ScanRequest.builder().tableName(tableName).attributesToGet("PK", "SK").build())
            .join();
    for (Map<String, AttributeValue> item : scanned.items()) {
      dynamoDb
          .deleteItem(DeleteItemRequest.builder().tableName(tableName).key(item).build())
          .join();
    }
  }

  /** 작품 메타 아이템 — 게시 상한(통산 N). 이 아이템의 존재가 "게시 이력 있음"이다. */
  public void putMeta(long animeId, int publishedCeiling) {
    Map<String, AttributeValue> item = new HashMap<>();
    item.put("PK", AttributeValue.fromS(animeId + "#meta"));
    item.put("SK", AttributeValue.fromS("meta"));
    item.put("publishedCeiling", AttributeValue.fromN(Integer.toString(publishedCeiling)));
    dynamoDb.putItem(PutItemRequest.builder().tableName(tableName).item(item).build()).join();
  }

  /** 뷰 아이템 — {@code payloadJson}은 {@code {"view":{...},"fillerOverlay":{...}?}} 형태다. */
  public void putBlock(long animeId, String lang, int n, String blockType, String payloadJson) {
    Map<String, AttributeValue> item = new HashMap<>();
    item.put("PK", AttributeValue.fromS(animeId + "#" + lang + "#" + n));
    item.put("SK", AttributeValue.fromS(blockType));
    item.put("payload", AttributeValue.fromM(EnhancedDocument.fromJson(payloadJson).toMap()));
    item.put("contentVersion", AttributeValue.fromS("test"));
    item.put("publishedAt", AttributeValue.fromS("2026-07-30T00:00:00Z"));
    dynamoDb.putItem(PutItemRequest.builder().tableName(tableName).item(item).build()).join();
  }

  /** view만 있는 최소 payload 헬퍼. */
  public void putSimpleBlock(long animeId, String lang, int n, String blockType) {
    putBlock(
        animeId,
        lang,
        n,
        blockType,
        "{\"view\":{\"marker\":\"%s-%s-%d\"}}".formatted(blockType, lang, n));
  }
}
