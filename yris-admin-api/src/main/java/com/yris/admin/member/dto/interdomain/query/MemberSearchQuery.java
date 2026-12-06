package com.yris.admin.member.dto.interdomain.query;

/**
 * 회원 목록·검색 요청 — 본문 칸을 <strong>받은 그대로</strong> 나른다. 기본값·범위 판정은 service가 한다(SPEC §3.1).
 *
 * <p>{@link #toString()}에 검색어 값을 넣지 않는다 — 이메일이 검색어로 오고, 이 record가 로그·예외에 찍히는 순간 그 주소가 남는다(LD-7).
 *
 * @param by 검색 기준 — {@code nickname}·{@code email}·{@code uid}. 없으면 {@code null}
 * @param q 검색어. 없으면 {@code null}
 * @param page 1부터 세는 페이지. 없으면 {@code null}
 * @param size 한 페이지 크기. 없으면 {@code null}
 */
public record MemberSearchQuery(String by, String q, Integer page, Integer size) {

  @Override
  public String toString() {
    return "MemberSearchQuery[by=%s, q=%s, page=%s, size=%s]"
        .formatted(by, q == null ? "null" : "(" + q.length() + " chars)", page, size);
  }
}
