package com.yris.core.inquiry.dto.interdomain.command;

/**
 * 접수 입력 — 회원·비회원이 같은 형태를 쓴다.
 *
 * <p>제출자 종류를 값으로 싣지 않는 것은 경로가 이미 그것을 정하기 때문이다: 회원 경로는 {@code userId}를, 비회원 경로는 {@code replyEmail}을
 * 채우고 서비스의 진입 메서드가 갈린다. 값으로 갈면 「회원인데 userId 가 없는」 조합이 표현 가능해진다.
 *
 * @param userId 회원 접수에서만 채워진다
 * @param replyEmail 비회원 접수의 회신 주소. 선택 카테고리에서 비어 오면 {@code null}
 */
public record SubmitInquiryCommand(
    String categorySlug, Long userId, String replyEmail, Content content) {

  /**
   * 폼 종류가 정하는 본문 — 쓰지 않는 칸은 {@code null}이다.
   *
   * @param report 가이드 오류 신고에서만 채워진다
   */
  public record Content(String title, String content, String requestedAnimeTitle, Report report) {}

  /**
   * 신고 대상과 분류.
   *
   * @param blockType 목차 항목. 「모르겠음」이면 {@code null}
   * @param lang 신고자가 보던 표시 언어
   */
  public record Report(
      Long animeId,
      Integer seasonNumber,
      Integer episodeNumber,
      String reportType,
      String blockType,
      String lang) {}
}
