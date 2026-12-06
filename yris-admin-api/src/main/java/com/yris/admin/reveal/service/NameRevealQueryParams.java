package com.yris.admin.reveal.service;

import com.yris.admin.reveal.exception.NameRevealException;

/**
 * 공개 회차 조회 파라미터의 검사 — 위반은 전부 {@code invalid-query}다(경로의 작품 식별자만 {@code invalid-request}).
 *
 * <p>파라미터를 문자열로 받아 여기서 검사하는 이유는 사실 목록과 같다 — 형식 위반을 프레임워크가 먼저 거르면 응답이 오류 카탈로그의 슬러그를 잃는다.
 */
final class NameRevealQueryParams {

  /** 쪽 크기 — 화면이 크기를 고르지 않는다. */
  static final int PAGE_SIZE = 20;

  /** 검색어 상한(앞뒤 공백을 걷은 뒤). */
  static final int QUERY_MAX_LENGTH = 100;

  /** 검색어가 없을 때의 패턴 — 표기 열이 비지 않아 전부 매치한다. */
  static final String MATCH_ALL = "%";

  /** {@code LIKE}에서 뜻을 갖는 문자를 리터럴로 만드는 이스케이프 문자 — SQL의 {@code ESCAPE}와 같은 값이다. */
  private static final String LIKE_ESCAPE = "\\";

  private NameRevealQueryParams() {}

  /** 종류 칸 — 화면의 칩 둘. 줄 종류 배열 리터럴을 함께 든다. */
  enum Kind {
    PERSON("person", "{person}"),
    ABILITY_BATTLE("ability-battle", "{ability,battle}");

    private final String slug;
    private final String rowKinds;

    Kind(String slug, String rowKinds) {
      this.slug = slug;
      this.rowKinds = rowKinds;
    }

    /** 이 칸에 드는 줄 종류의 배열 리터럴. */
    String rowKinds() {
      return rowKinds;
    }
  }

  /** 경로의 작품 식별자 — 양수여야 한다(호출 조립의 잘못이라 요청 위반이다). */
  static long animeId(long animeId) {
    if (animeId <= 0) {
      throw NameRevealException.invalidRequest(
          "animeId must be a positive integer: %d".formatted(animeId));
    }
    return animeId;
  }

  /** 종류 칸 — 생략은 인물이다. */
  static Kind kind(String raw) {
    if (raw == null) {
      return Kind.PERSON;
    }
    String slug = raw.trim();
    for (Kind kind : Kind.values()) {
      if (kind.slug.equals(slug)) {
        return kind;
      }
    }
    throw NameRevealException.invalidQuery(
        "kind must be person or ability-battle: %s".formatted(raw));
  }

  /**
   * 검색 패턴 — 앞뒤 공백을 걷고, 비면 전부 매치다. 검색어 안의 와일드카드는 글자 그대로 맞춘다.
   *
   * <p>이스케이프 문자 자신을 먼저 바꾼다 — 나중에 바꾸면 방금 붙인 이스케이프 문자까지 다시 이스케이프돼 패턴이 뒤틀린다.
   */
  static String pattern(String raw) {
    if (raw == null) {
      return MATCH_ALL;
    }
    String q = raw.trim();
    if (q.length() > QUERY_MAX_LENGTH) {
      throw NameRevealException.invalidQuery(
          "q must be at most %d characters: %d".formatted(QUERY_MAX_LENGTH, q.length()));
    }
    if (q.isEmpty()) {
      return MATCH_ALL;
    }
    String escaped =
        q.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
            .replace("%", LIKE_ESCAPE + "%")
            .replace("_", LIKE_ESCAPE + "_");
    return "%" + escaped + "%";
  }

  /** 쪽 번호 — 생략은 첫 쪽이다. 범위를 넘는 번호는 막지 않는다(빈 목록과 전체 수가 답이다). */
  static int page(String raw) {
    if (raw == null) {
      return 1;
    }
    int page;
    try {
      page = Integer.parseInt(raw.trim());
    } catch (NumberFormatException exception) {
      throw invalidPage(raw);
    }
    if (page < 1) {
      throw invalidPage(raw);
    }
    return page;
  }

  private static NameRevealException invalidPage(String raw) {
    return NameRevealException.invalidQuery("page must be a positive integer: %s".formatted(raw));
  }
}
