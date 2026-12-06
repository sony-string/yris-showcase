package com.yris.admin.reveal.service;

import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult.RowChange;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult.Views;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 함수의 결과 JSON을 응답 결과로 옮긴다 — 줄별 변화는 그대로, 뷰 목록은 상태·사람 수정·방향별로 센다.
 *
 * <p>뷰 수의 상태 칸은 {@code GET /rebuild-pending}과 같다 — 승인·게시 중·숨김, 나머지(초안·검증)는 «그 밖»이고 넷의 합이 전체다. 사람
 * 수정본은 상태와 겹쳐 센다 — 저장 안내의 «다시 볼 뷰» 수다.
 *
 * <p>결과가 예상 모양이 아니면 계약 결함이라 서버 오류로 올린다(500). 화면이 그 값으로 저장을 판단하므로, 모르는 모양을 0으로 채워 넘기지 않는다.
 */
@Service
public class NameRevealResultTranslator {

  private static final String STATUS_APPROVED = "approved";
  private static final String STATUS_PUBLISHED = "published";
  private static final String STATUS_HIDDEN = "hidden";
  private static final String DIRECTION_MASK = "mask";
  private static final String DIRECTION_UNMASK = "unmask";

  private final ObjectMapper objectMapper;

  public NameRevealResultTranslator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * 결과 한 벌.
   *
   * @param json 계약 결과 JSON 원문 — {@code {rows, views, change_ids}}
   * @throws IllegalStateException 모양이 어긋났다
   */
  public NameRevealResult translate(String json) {
    JsonNode root = objectMapper.readTree(json);
    if (root == null || !root.isObject()) {
      throw malformed("result is not an object", json);
    }
    return new NameRevealResult(
        rows(array(root, "rows", json)),
        views(array(root, "views", json)),
        changeIds(array(root, "change_ids", json)));
  }

  private static List<RowChange> rows(JsonNode rows) {
    List<RowChange> changes = new ArrayList<>(rows.size());
    for (JsonNode row : rows) {
      JsonNode nameKey = row.get("name_key");
      JsonNode direction = row.get("direction");
      if (nameKey == null || !nameKey.isString() || direction == null || !direction.isString()) {
        throw malformed("row lacks name_key or direction", row.toString());
      }
      changes.add(
          new RowChange(
              nameKey.asString(),
              integer(row, "before"),
              integer(row, "after"),
              direction.asString(),
              integer(row, "range_from"),
              integer(row, "range_to")));
    }
    return changes;
  }

  private static Views views(JsonNode views) {
    long approved = 0;
    long published = 0;
    long hidden = 0;
    long adminEditedCount = 0;
    long mask = 0;
    long unmask = 0;
    for (JsonNode view : views) {
      if (!view.isObject()) {
        throw malformed("view is not an object", view.toString());
      }
      String status = text(view, "view_status");
      if (STATUS_APPROVED.equals(status)) {
        approved++;
      } else if (STATUS_PUBLISHED.equals(status)) {
        published++;
      } else if (STATUS_HIDDEN.equals(status)) {
        hidden++;
      }
      JsonNode adminEdited = view.get("admin_edited");
      if (adminEdited != null && adminEdited.isBoolean() && adminEdited.booleanValue()) {
        adminEditedCount++;
      }
      String direction = text(view, "direction");
      if (DIRECTION_MASK.equals(direction)) {
        mask++;
      } else if (DIRECTION_UNMASK.equals(direction)) {
        unmask++;
      }
    }
    long total = views.size();
    return new Views(
        total,
        approved,
        published,
        hidden,
        total - approved - published - hidden,
        adminEditedCount,
        mask,
        unmask);
  }

  private static List<Long> changeIds(JsonNode changeIds) {
    List<Long> ids = new ArrayList<>(changeIds.size());
    for (JsonNode id : changeIds) {
      if (!id.isIntegralNumber()) {
        throw malformed("change id is not an integer", id.toString());
      }
      ids.add(id.asLong());
    }
    return ids;
  }

  private static JsonNode array(JsonNode root, String field, String json) {
    JsonNode node = root.get(field);
    if (node == null || !node.isArray()) {
      throw malformed("result lacks the array " + field, json);
    }
    return node;
  }

  /** 문자열 칸 — 없거나 {@code null}이거나 문자열이 아니면 {@code null}이다(모르는 값은 어느 칸에도 세지 않는다). */
  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value != null && value.isString() ? value.asString() : null;
  }

  /** 정수 칸 — {@code null}은 그대로 {@code null}이다(끝까지 가림·구간 없음). */
  private static Integer integer(JsonNode row, String field) {
    JsonNode node = row.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isIntegralNumber()) {
      throw malformed(field + " is not an integer", row.toString());
    }
    return node.asInt();
  }

  private static IllegalStateException malformed(String what, String json) {
    return new IllegalStateException("name reveal contract result: %s: %s".formatted(what, json));
  }
}
