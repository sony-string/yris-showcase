package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult.OttError;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult.OttStatus;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitleOttStatus;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 작품 상태 함수 — 목록과 작품 조회가 같은 이 함수 하나로 계산한다(LD-6, SPEC-FDH-409-admin §5.4).
 *
 * <ol>
 *   <li>작품 칸 {@code TMDB} 단계 오류, 또는 붙은 OTT({@code titleCount > 0})의 상태 행 오류 → {@code FAILED}
 *   <li>붙은 OTT 0개, 붙은 OTT 중 {@code missing}, 또는 러닝타임 빈 회차 → {@code INCOMPLETE}
 *   <li>그 밖 → {@code OK}
 * </ol>
 *
 * <p>누락·실패는 붙은 OTT만 센다(SD-14). 우리 회차 연결은 상태에 들어가지 않는다(SD-16).
 */
public final class CowatchStatus {

  public static final String OK = "OK";
  public static final String INCOMPLETE = "INCOMPLETE";
  public static final String FAILED = "FAILED";

  private CowatchStatus() {}

  /**
   * @param tmdbFailed 작품 칸 {@code TMDB} 단계 오류가 있나
   * @param ottStatus OTT마다 상태({@link #ottStatus})
   * @param episodeCount 지우지 않은 회차 전부(TMDB에서 빠진 회차 포함)
   * @param runtimeCount 러닝타임이 있는 회차 수
   */
  public static String of(
      boolean tmdbFailed, List<OttStatus> ottStatus, long episodeCount, long runtimeCount) {
    if (tmdbFailed || ottStatus.stream().anyMatch(status -> status.lastError() != null)) {
      return FAILED;
    }
    boolean noneAttached = ottStatus.stream().allMatch(status -> status.titleCount() == 0);
    boolean missing = ottStatus.stream().anyMatch(OttStatus::missing);
    if (noneAttached || missing || runtimeCount < episodeCount) {
      return INCOMPLETE;
    }
    return OK;
  }

  /**
   * OTT마다 상태 — 늘 {@link Provider} 순서로 셋(SPEC-FDH-409-admin §3.3 {@code ottStatus}).
   *
   * @param titleCounts OTT → 지우지 않은 OTT 작품 수(없으면 0)
   * @param linkCounts OTT → 링크 코드가 있는 지우지 않은 회차 수(없으면 0)
   * @param rows OTT → 상태 행(없으면 없음)
   */
  public static List<OttStatus> ottStatus(
      Map<Provider, Long> titleCounts,
      Map<Provider, Long> linkCounts,
      Map<Provider, CowatchTitleOttStatus> rows,
      long episodeCount) {
    List<OttStatus> statuses = new ArrayList<>(Provider.values().length);
    for (Provider provider : Provider.values()) {
      long titleCount = titleCounts.getOrDefault(provider, 0L);
      long linkCount = linkCounts.getOrDefault(provider, 0L);
      CowatchTitleOttStatus row = rows.get(provider);
      OttError lastError =
          titleCount > 0 && row != null && row.getLastErrorCode() != null
              ? new OttError(
                  provider.name(),
                  row.getLastErrorCode(),
                  row.getLastErrorMessage(),
                  row.getLastErrorAt())
              : null;
      statuses.add(
          new OttStatus(
              provider.name(),
              titleCount,
              linkCount,
              titleCount > 0 && linkCount < episodeCount,
              lastError,
              row == null ? null : row.getLastCollectedAt()));
    }
    return List.copyOf(statuses);
  }

  public static boolean isKnown(String status) {
    return OK.equals(status) || INCOMPLETE.equals(status) || FAILED.equals(status);
  }
}
