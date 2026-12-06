package com.yris.core.event.controller.external;

import com.yris.core.event.dto.api.external.response.KurumiMarketResponse;
import com.yris.core.event.dto.interdomain.result.KurumiMarketResult;
import com.yris.core.event.service.KurumiMarketService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 쿠루미 이벤트 「오늘의 시장」 경계 — 누구나 읽는다(로그인 불요).
 *
 * <p>코스피·코스닥 지수를 그 순서로 준다. 원천(네이버 금융)을 읽지 못할 수 있고, 줄 값이 없으면 503 {@code
 * event-market-unavailable}이다. 화면은 실패를 늘 견딘다(숫자 없이 고정 문구).
 */
@RestController
@RequiredArgsConstructor
public class KurumiMarketController {

  static final String PATH = "/v1/events/kurumi/market";

  private final KurumiMarketService kurumiMarketService;

  @GetMapping(PATH)
  KurumiMarketResponse market() {
    KurumiMarketResult market = kurumiMarketService.market();
    return new KurumiMarketResponse(
        market.indices().stream()
            .map(
                index ->
                    new KurumiMarketResponse.Index(
                        index.code(), index.value(), index.change(), index.changeRate()))
            .toList(),
        market.marketStatus().name(),
        market.asOf());
  }
}
