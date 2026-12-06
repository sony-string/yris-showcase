package com.yris.admin.review.service;

import java.util.Collection;

/**
 * 네이티브 조회에 넘기는 PostgreSQL 배열 리터럴 — 목록 파라미터를 문장 하나로 받기 위한 것이다.
 *
 * <p>목록을 바인드 자리 여러 개로 펼치면 원소 수가 곧 SQL 모양이 되고, 빈 목록은 문법 오류가 된다. 배열 리터럴 하나를 SQL에서 캐스팅하면 원소 수와 무관하게 같은
 * 문장이고 빈 목록도 그대로 빈 배열이다. 원소는 늘 따옴표로 싸고 따옴표·역슬래시만 이스케이프한다.
 */
final class PgArrayLiteral {

  private PgArrayLiteral() {}

  /** 문자열 배열 리터럴. */
  static String text(Collection<String> values) {
    StringBuilder literal = new StringBuilder("{");
    boolean first = true;
    for (String value : values) {
      if (!first) {
        literal.append(',');
      }
      first = false;
      literal.append('"').append(value.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
    }
    return literal.append('}').toString();
  }

  /** 정수 배열 리터럴. */
  static String integers(Collection<Integer> values) {
    StringBuilder literal = new StringBuilder("{");
    boolean first = true;
    for (Integer value : values) {
      if (!first) {
        literal.append(',');
      }
      first = false;
      literal.append(value.intValue());
    }
    return literal.append('}').toString();
  }
}
