package com.yris.admin.policy.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/policies} — 두 정책의 버전 목록(ARCH §5).
 *
 * @param policies {@code privacy-policy}, {@code terms} 순
 */
public record PolicyListResponse(List<PolicyItem> policies) {

  /**
   * 정책 하나.
   *
   * @param slug 정책 슬러그
   * @param versions 번호 내림차순, 작성 중 포함
   */
  public record PolicyItem(String slug, List<VersionItem> versions) {}

  /**
   * 버전 한 줄.
   *
   * @param status {@code DRAFT}·{@code ACTIVE}·{@code SUPERSEDED}
   * @param publishedAt 작성 중이면 null
   * @param publishedBy 시행 기록이 없으면 null
   * @param lastSavedBy 그 버전이 된 작성본의 마지막 저장 행위자, 없으면 null
   * @param lastSavedAt 그 마지막 저장 시각, 없으면 null
   */
  public record VersionItem(
      int version,
      String status,
      Instant publishedAt,
      String publishedBy,
      String lastSavedBy,
      Instant lastSavedAt) {}
}
