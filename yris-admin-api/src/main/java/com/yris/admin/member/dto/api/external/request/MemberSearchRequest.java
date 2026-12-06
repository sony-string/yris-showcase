package com.yris.admin.member.dto.api.external.request;

/**
 * {@code POST /v1/members/search} 본문 — 형태 정본은 ARCH-FDH-294 §5. 기본값·범위 판정은 service가 한다.
 *
 * <p>검색어를 본문에만 받는 것은 이메일이 로드밸런서 로그·APM·브라우저 기록에 남지 않게 하기 위해서다(LD-7). 같은 이유로 {@link #toString()}에
 * 검색어 값을 넣지 않는다. 모르는 키는 무시한다.
 *
 * @param by {@code nickname}·{@code email}·{@code uid}. 없거나 비면 {@code nickname}
 * @param q 검색어. 없거나 비면 전체 목록
 * @param page 1 이상. 없으면 1
 * @param size 1~100. 없으면 20
 */
public record MemberSearchRequest(String by, String q, Integer page, Integer size) {

  @Override
  public String toString() {
    return "MemberSearchRequest[by=%s, q=%s, page=%s, size=%s]"
        .formatted(by, q == null ? "null" : "(" + q.length() + " chars)", page, size);
  }
}
