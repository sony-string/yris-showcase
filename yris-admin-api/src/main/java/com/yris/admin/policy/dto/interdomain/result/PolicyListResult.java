package com.yris.admin.policy.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 두 정책의 버전 목록 — {@code privacy-policy}, {@code terms} 순(FR-2).
 *
 * @param policies 정책마다 한 줄
 */
public record PolicyListResult(List<PolicyItem> policies) {

  public PolicyListResult {
    policies = List.copyOf(policies);
  }

  /**
   * 정책 하나.
   *
   * @param slug 정책 슬러그
   * @param versions 번호 내림차순, 같은 번호면 작성 중이 앞. 정책 행이 없으면 비어 있다
   */
  public record PolicyItem(String slug, List<VersionItem> versions) {

    public PolicyItem {
      versions = List.copyOf(versions);
    }
  }

  /**
   * 버전 한 줄.
   *
   * @param status {@code DRAFT}·{@code ACTIVE}·{@code SUPERSEDED}
   * @param publishedAt 시행 시각 — 작성 중이면 null
   * @param publishedBy 시행 기록의 행위자 — 기록이 없으면 null
   * @param lastSavedBy 그 버전이 된 작성본의 마지막 저장 행위자 — 없으면 null
   * @param lastSavedAt 그 마지막 저장의 기록 시각 — 없으면 null
   */
  public record VersionItem(
      int version,
      String status,
      Instant publishedAt,
      String publishedBy,
      String lastSavedBy,
      Instant lastSavedAt) {}
}
