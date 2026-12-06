package com.yris.admin.review.service;

import com.yris.admin.common.contract.SourceFactScope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 항목 삭제의 하한 — 지우면 그 배열에 남는 항목이 하한 아래로 내려가는 원소를 가린다.
 *
 * <p><strong>목록의 «지울 수 없는 항목»과 쓰기의 거절이 이 판정 하나를 쓴다.</strong> 화면이 지우기 버튼을 열어 둔 항목을 서버가 하한으로 거절하거나 그
 * 반대가 되지 않게 한다.
 *
 * <p>하한은 필드 규칙의 항목 배열 칸이 정한다(하한이 없거나 0이면 마지막 원소도 지울 수 있다 — 관계·세부 항목 등). 남는 수는 <strong>실효 원소
 * 수</strong>로 센다: 지금 원소 수에서, 같은 사실·같은 배열에 열려 있는 다른 원소의 항목 삭제 명령 수를 뺀다. 그 명령의 지문이 지금 원소와 맞을 때만 센다 —
 * 지문이 어긋난 대기 삭제는 소화 때 낡은 지문으로 실패하므로 원소를 지우지 않는다.
 */
final class FactItemBounds {

  private FactItemBounds() {}

  /**
   * 하한 규칙 하나 — 그 블록의 항목 배열 칸.
   *
   * @param itemPath 칸이 사는 항목 경로(숫자 마디 없음, 빈 문자열은 사실 최상위)
   * @param field 배열 칸 이름
   * @param minItems 하한
   */
  record Bound(String itemPath, String field, int minItems) {

    /** 배열 자체의 항목 경로 — 사실 안 배열 경로에서 숫자 마디를 뺀 값과 견준다. */
    String arraySchemaPath() {
      return itemPath.isEmpty() ? field : itemPath + "." + field;
    }
  }

  /**
   * 지울 수 없는 원소 경로 — 사실 안 경로 순.
   *
   * @param payload 사실 본문
   * @param itemDigests 항목 경로 → 지금 원소의 전체 지문
   * @param bounds 그 블록의 하한 규칙
   * @param pendingRemovals 같은 사실에 열려 있는 항목 삭제 명령 — 이 요청이 거두는 명령은 부르는 쪽이 뺀다
   */
  static Set<String> nonRemovable(
      JsonNode payload,
      Map<String, String> itemDigests,
      Collection<Bound> bounds,
      Collection<SourceFactScope> pendingRemovals) {
    Set<String> blocked = new LinkedHashSet<>();
    if (bounds.isEmpty() || payload == null) {
      return blocked;
    }
    List<ArrayAt> arrays = new ArrayList<>();
    collectArrays(payload, "", arrays);
    for (ArrayAt array : arrays) {
      String schemaPath = schemaPath(array.path());
      Bound bound =
          bounds.stream()
              .filter(candidate -> candidate.arraySchemaPath().equals(schemaPath))
              .findFirst()
              .orElse(null);
      if (bound == null || bound.minItems() < 1) {
        continue;
      }
      for (int index = 0; index < array.size(); index++) {
        String elementPath = array.path() + "." + index;
        long pendingOthers =
            pendingRemovals.stream()
                .filter(removal -> parentOf(removal.path()).equals(array.path()))
                .filter(removal -> !removal.path().equals(elementPath))
                .filter(removal -> digestMatches(removal, itemDigests))
                .map(SourceFactScope::path)
                .distinct()
                .count();
        if (array.size() - pendingOthers - 1 < bound.minItems()) {
          blocked.add(elementPath);
        }
      }
    }
    return blocked;
  }

  /** 사실 안 경로에서 숫자 마디를 뺀 항목 경로 — 필드 규칙의 키 모양이다. */
  static String schemaPath(String path) {
    StringBuilder schema = new StringBuilder();
    for (String segment : path.split("\\.")) {
      if (segment.isEmpty() || isIndex(segment)) {
        continue;
      }
      if (!schema.isEmpty()) {
        schema.append('.');
      }
      schema.append(segment);
    }
    return schema.toString();
  }

  /** 마지막 마디를 뗀 경로 — 최상위 원소면 빈 문자열이다. */
  static String parentOf(String path) {
    int dot = path.lastIndexOf('.');
    return dot < 0 ? "" : path.substring(0, dot);
  }

  private static boolean digestMatches(SourceFactScope removal, Map<String, String> itemDigests) {
    String current = itemDigests.get(removal.path());
    return current != null && current.equals(removal.itemDigest());
  }

  /** 객체 원소를 담은 배열 전부 — 경로는 파이프라인 항목 경로와 같은 표기(점 구분, 배열 원소는 번호)다. */
  private static void collectArrays(JsonNode node, String path, List<ArrayAt> arrays) {
    if (node.isObject()) {
      for (Map.Entry<String, JsonNode> entry : node.properties()) {
        String child = path.isEmpty() ? entry.getKey() : path + "." + entry.getKey();
        collectArrays(entry.getValue(), child, arrays);
      }
    } else if (node.isArray()) {
      boolean holdsObjects = false;
      for (int index = 0; index < node.size(); index++) {
        JsonNode element = node.get(index);
        holdsObjects |= element.isObject();
        collectArrays(element, path + "." + index, arrays);
      }
      if (holdsObjects) {
        arrays.add(new ArrayAt(path, node.size()));
      }
    }
  }

  private static boolean isIndex(String segment) {
    return !segment.isEmpty() && segment.chars().allMatch(Character::isDigit);
  }

  private record ArrayAt(String path, int size) {}
}
