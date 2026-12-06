package com.yris.core.trending.controller.external;

import com.yris.core.trending.dto.api.external.request.TrendingRequest;
import com.yris.core.trending.dto.api.external.response.TrendingResponse;
import com.yris.core.trending.dto.interdomain.query.TrendingQuery;
import com.yris.core.trending.dto.interdomain.result.TrendingResult;
import com.yris.core.trending.service.TrendingService;
import jakarta.validation.Valid;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 지금 많이 보는 가이드 — 인증 없음(헤더가 와도 보지 않는다). 순위는 5분마다 바뀌므로 60초 동안 브라우저·중간 캐시에 두어도 된다.
 *
 * <p>경로가 {@code anime} 단수인 것은 backend/api.md URL 네이밍 예외 ②(불가산 명사)다.
 */
@RestController
@RequiredArgsConstructor
public class TrendingController {

  private final TrendingService trendingService;

  @GetMapping("/v1/anime/trending")
  ResponseEntity<TrendingResponse> getTrending(@Valid TrendingRequest request) {
    TrendingResult result = trendingService.load(new TrendingQuery(request.lang()));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic())
        .body(
            new TrendingResponse(
                result.takenAt(),
                result.items().stream().map(TrendingController::toResponse).toList()));
  }

  private static TrendingResponse.Item toResponse(TrendingResult.Item item) {
    return new TrendingResponse.Item(
        item.rank(),
        item.animeId(),
        item.title(),
        item.coverUrl(),
        item.trendKind() == null
            ? null
            : new TrendingResponse.Trend(item.trendKind(), item.trendDelta()));
  }
}
