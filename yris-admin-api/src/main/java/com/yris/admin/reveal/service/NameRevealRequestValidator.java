package com.yris.admin.reveal.service;

import com.yris.admin.reveal.dto.interdomain.command.RevertNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.SaveNameRevealCommand;
import com.yris.admin.reveal.exception.NameRevealException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 미리보기·저장·되돌리기 본문의 검사 — 위반은 전부 {@code invalid-request}이고 계약 함수를 부르지 않는다.
 *
 * <p>검사를 통과한 줄은 계약 함수의 인자 원소로 바꿔 돌려준다. 원소는 순서를 지키는 맵이고, 바꿀 줄의 새 값 자리는 값이 {@code null}이어도 키를 둔다 —
 * 계약은 키가 있고 값이 비면 «끝까지 가림», 키가 없으면 «바꾸지 않음»으로 읽는다. 그래서 직렬화에서 {@code null}을 지우는 설정을 쓰지 않는다.
 *
 * <p>묶음 줄 전부를 실었는지는 여기서 보지 않는다 — 지금 줄 집합을 아는 것은 계약이고, 다르면 충돌로 돌려준다.
 */
final class NameRevealRequestValidator {

  /** 한 번에 싣는 줄의 상한. */
  static final int MAX_ROWS = 100;

  /** 새 공개 회차의 상한. */
  static final int MAX_REVEAL_START = 9_999;

  /** 사유 상한(앞뒤 공백을 걷은 뒤). */
  static final int REASON_MAX_LENGTH = 1_000;

  /** 열 때 본 근거의 어휘 — 근거가 없던 줄은 {@code null}이다. */
  private static final Set<String> BASES = Set.of("registry", "link", "subtitle", "manual");

  private NameRevealRequestValidator() {}

  /** 미리보기·저장의 줄 → 계약 인자 원소. 바꿀 줄이 하나 이상이어야 한다. */
  static List<Map<String, Object>> changeRows(List<SaveNameRevealCommand.Row> rows) {
    requireRowCount(rows);
    Set<String> seen = new HashSet<>();
    List<Map<String, Object>> elements = new ArrayList<>(rows.size());
    boolean anyChange = false;
    for (SaveNameRevealCommand.Row row : rows) {
      if (row == null) {
        throw NameRevealException.invalidRequest("rows must not contain null");
      }
      Map<String, Object> element =
          element(row.nameKey(), row.seenRevealStart(), row.seenBasis(), seen);
      if (Boolean.TRUE.equals(row.change())) {
        anyChange = true;
        element.put("reveal_start", revealStart(row.nameKey(), row.revealStart()));
      }
      elements.add(element);
    }
    if (!anyChange) {
      throw NameRevealException.invalidRequest("at least one row must have change: true");
    }
    return elements;
  }

  /** 되돌리기의 줄 → 계약 인자 원소. 되돌릴 줄이 하나 이상이어야 한다. */
  static List<Map<String, Object>> revertRows(List<RevertNameRevealCommand.Row> rows) {
    requireRowCount(rows);
    Set<String> seen = new HashSet<>();
    List<Map<String, Object>> elements = new ArrayList<>(rows.size());
    boolean anyRevert = false;
    for (RevertNameRevealCommand.Row row : rows) {
      if (row == null) {
        throw NameRevealException.invalidRequest("rows must not contain null");
      }
      Map<String, Object> element =
          element(row.nameKey(), row.seenRevealStart(), row.seenBasis(), seen);
      if (Boolean.TRUE.equals(row.revert())) {
        anyRevert = true;
        element.put("revert", true);
      }
      elements.add(element);
    }
    if (!anyRevert) {
      throw NameRevealException.invalidRequest("at least one row must have revert: true");
    }
    return elements;
  }

  /** 저장·되돌리기 사유 — 앞뒤 공백을 걷은 값. */
  static String reason(String raw) {
    if (raw == null || raw.isBlank()) {
      throw NameRevealException.invalidRequest("reason is required");
    }
    String reason = raw.trim();
    if (reason.length() > REASON_MAX_LENGTH) {
      throw NameRevealException.invalidRequest(
          "reason must be at most %d characters: %d".formatted(REASON_MAX_LENGTH, reason.length()));
    }
    return reason;
  }

  private static void requireRowCount(List<?> rows) {
    if (rows == null || rows.isEmpty() || rows.size() > MAX_ROWS) {
      throw NameRevealException.invalidRequest(
          "rows must have 1 to %d elements: %s"
              .formatted(MAX_ROWS, rows == null ? "null" : rows.size()));
    }
  }

  /** 줄 공통 — 이름 키와 열 때 본 값. 이름 키는 손대지 않고 그대로 싣는다(키에 공백이 들 수 있다). */
  private static Map<String, Object> element(
      String nameKey, Integer seenRevealStart, String seenBasis, Set<String> seen) {
    if (nameKey == null || nameKey.isBlank()) {
      throw NameRevealException.invalidRequest("nameKey must not be blank");
    }
    if (!seen.add(nameKey)) {
      throw NameRevealException.invalidRequest("nameKey appears twice: " + nameKey);
    }
    if (seenBasis != null && !BASES.contains(seenBasis)) {
      throw NameRevealException.invalidRequest(
          "seenBasis must be null or one of %s: %s".formatted(BASES, seenBasis));
    }
    Map<String, Object> seenValues = new LinkedHashMap<>();
    seenValues.put("reveal_start", seenRevealStart);
    seenValues.put("basis", seenBasis);
    Map<String, Object> element = new LinkedHashMap<>();
    element.put("name_key", nameKey);
    element.put("seen", seenValues);
    return element;
  }

  private static Integer revealStart(String nameKey, Integer revealStart) {
    if (revealStart != null && (revealStart < 1 || revealStart > MAX_REVEAL_START)) {
      throw NameRevealException.invalidRequest(
          "revealStart must be null or 1 to %d: %s %d"
              .formatted(MAX_REVEAL_START, nameKey, revealStart));
    }
    return revealStart;
  }
}
