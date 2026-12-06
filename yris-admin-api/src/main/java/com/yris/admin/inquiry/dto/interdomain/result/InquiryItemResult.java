package com.yris.admin.inquiry.dto.interdomain.result;

import java.time.Instant;

/**
 * 문의 한 줄 — 목록과 상세가 공유하는 부분이다.
 *
 * <p>제출자·신고를 중첩 객체로 두는 것은 두 묶음이 통째로 없을 수 있기 때문이다 — 신고가 아니면 {@code report}가 없고, 제출자 정보는 종류에 따라 채워지는
 * 칸이 다르다.
 *
 * @param displayTitle 저장하지 않고 읽을 때 만드는 한 줄 제목
 * @param assigneeAdminId 담당자. 접수 상태면 {@code null}
 */
public record InquiryItemResult(
    long id,
    String category,
    String categoryLabel,
    String status,
    String displayTitle,
    Submitter submitter,
    String assigneeAdminId,
    Report report,
    Instant createdAt,
    Instant closedAt) {

  /**
   * 제출자 — 회원·비회원이 채우는 칸이 다르다.
   *
   * @param uid 회원의 대외 식별자. 비회원이거나 연결이 끊겼으면 {@code null}
   * @param emailVerified 회원 이메일의 소유 확인 여부
   * @param emailStatus 비회원 이메일의 상태({@code present}·{@code purged}·{@code not-provided}). 회원은 {@code
   *     null}
   */
  public record Submitter(
      String type,
      String uid,
      String name,
      String email,
      Boolean emailVerified,
      String emailStatus) {}

  /**
   * 신고 맥락 — 가이드 오류 신고에서만 채워진다.
   *
   * @param animeTitle 한국어 제목. 미저작이면 {@code null}
   * @param blockType 목차 항목. 「모르겠음」이면 {@code null}
   */
  public record Report(
      Long animeId,
      Integer seasonNumber,
      Integer episodeNumber,
      String animeTitle,
      String blockType,
      String reportType,
      String lang) {}
}
