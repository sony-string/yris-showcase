package com.yris.core.progress.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/users/me/reading-history} 200 응답 (ARCH §5 · FR-15).
 *
 * <p>뷰 주도 계약이다(PRD §7) — 소비 화면(FDH-26 이어보기 섹션)이 <b>받은 순서 그대로</b> 그린다. 정렬·{@code landing} 조립은 서버가 끝내
 * 놓았다(§6 D-8).
 *
 * <p>커버 이미지는 이 계약에 없다 — 공개 커버 asset(decisions.md D-38)의 제공 경로는 소비 화면 소유 스토리와 협의할 몫이다(ARCH §5).
 */
public record ReadingHistoryResponse(List<Item> items) {

  /**
   * 작품 하나.
   *
   * <p>{@code progress}·{@code recentView}는 <b>null일 수 있다</b>(그 축을 아직 안 쓴 작품). 반면 {@code landing}은
   * 항상 있다 — 두 축 중 하나라도 있어야 목록에 오르고, 최근 조회가 없으면 진행도로 폴백하기 때문이다(SD-1).
   */
  public record Item(
      long animeId,
      Title title,
      EpisodePosition landing,
      AxisState progress,
      AxisState recentView) {}

  /** 작품 제목 2언어 — 표시 언어 선택은 FE가 한다(decisions.md D-39 · SD-8). */
  public record Title(String ko, String en) {}

  /** 착지 위치 — (시즌, 시즌 내 회차)(decisions.md D-35). */
  public record EpisodePosition(int season, int episode) {}

  /** 한 축의 현재 값. {@code updatedAt}은 ISO-8601 UTC(backend/api.md). */
  public record AxisState(int season, int episode, Instant updatedAt) {}
}
