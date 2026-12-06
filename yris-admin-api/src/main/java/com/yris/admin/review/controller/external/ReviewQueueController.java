package com.yris.admin.review.controller.external;

import com.yris.admin.review.dto.api.external.response.ReviewQueueResponse;
import com.yris.admin.review.dto.interdomain.query.ReviewQueueQuery;
import com.yris.admin.review.dto.interdomain.result.ReviewQueueResult;
import com.yris.admin.review.service.ReviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 검수 목록의 HTTP 경계 — 탭 스트립·축 바의 모수.
 *
 * <p><strong>질의 파라미터를 문자열로, {@code required = false}로 받는다.</strong> 형식·어휘 위반을 프레임워크가 먼저 거절하면 응답이 오류
 * 카탈로그의 슬러그를 잃고, 언어 생략을 프레임워크가 거절하면 «조회 파라미터 위반»이 «요청 위반»으로 나간다.
 *
 * <p>경로가 단수 {@code anime}인 것은 그 낱말이 불가산 명사라서다 — 복수 명사 규약의 명시 예외다.
 */
@RestController
@RequestMapping("/v1/anime")
public class ReviewQueueController {

  private final ReviewService reviewService;

  public ReviewQueueController(ReviewService reviewService) {
    this.reviewService = reviewService;
  }

  /**
   * 목록.
   *
   * @param boundary 경계 회차. 생략하면 그 언어의 최대 경계다
   * @param lang 뷰 언어 — 필수다
   * @param unreviewedOnly 참이면 검수 대상만. 생략은 전 상태다
   */
  @GetMapping("/{animeId}/views")
  public ReviewQueueResponse views(
      @PathVariable long animeId,
      @RequestParam(name = "boundary", required = false) String boundary,
      @RequestParam(name = "lang", required = false) String lang,
      @RequestParam(name = "unreviewedOnly", required = false) String unreviewedOnly) {
    ReviewQueueResult result =
        reviewService.queue(new ReviewQueueQuery(animeId, boundary, lang, unreviewedOnly));
    return new ReviewQueueResponse(
        result.maxBoundary(),
        result.items().stream()
            .map(
                item ->
                    new ReviewQueueResponse.Item(
                        item.viewKey(),
                        item.blockType(),
                        item.status(),
                        item.signalCount(),
                        item.batchApprovable(),
                        item.rebuildPending(),
                        item.rebuildPendingAt(),
                        item.rebuildPendingOrigin(),
                        item.revisitView()))
            .toList());
  }
}
