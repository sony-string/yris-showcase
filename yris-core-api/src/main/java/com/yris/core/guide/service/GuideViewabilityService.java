package com.yris.core.guide.service;

import com.yris.core.guide.dto.interdomain.query.GuideViewabilityQuery;
import com.yris.core.guide.dto.interdomain.result.GuideViewabilityResult;
import com.yris.core.guide.repository.GuideViewRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 작품별 가이드 열람 가능 여부 — 작품 목록이 카드의 「가이드 준비 중」을 가르는 데 쓴다 (ARCH-FDH-27 LD-12).
 *
 * <p>판정은 «게시 상한 회차 이내에 공개된 회차가 하나라도 있는가»다. 게시 축(DynamoDB)과 공개 축(PG)은 별개라서, 게시본이 올라가 있어도 그 범위의 회차가
 * 전부 가려져 있으면 볼 수 있는 가이드가 없다. 회차마다 게시본이 있는지는 보지 않는다 — 상한 이내의 빈 회차는 가이드 화면이 받는다.
 *
 * <p><b>실패를 던지지 않는다.</b> 목록은 이 값 없이도 서야 하므로, 판정하지 못한 작품은 결과에서 빼고 호출부가 «모름»으로 내보낸다. 「없음」으로 답하지 않는 것이
 * 요점이다 — 그렇게 답하면 저장소 장애가 전 작품의 진입 차단으로 번진다.
 *
 * <p>트랜잭션을 열지 않는다. 게시 상한을 기다리는 동안 DB 커넥션을 쥐지 않아야 하고, 뒤따르는 회차 축 읽기는 단문 하나라 묶을 것이 없다.
 *
 * <p>판정 사본({@link GuideViewabilitySnapshot})이 켜져 있고 한 번이라도 채워졌으면 요청은 저장소를 부르지 않고 사본만 읽는다. 사본에 없는
 * 작품은 위와 같이 «모름»이다. 꺼져 있거나 아직 채워지지 않았으면 요청마다 저장소에 묻는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuideViewabilityService {

  /** BatchGetItem 한 콜의 키 한도 — 저장소 제약이다. */
  private static final int BATCH_KEY_LIMIT = 100;

  /** 저장소 응답을 기다리는 상한. 목록 응답이 저장소에 물리는 시간을 묶는다. */
  private static final Duration WAIT_LIMIT = Duration.ofMillis(300);

  private final GuideViewRepository viewRepository;
  private final GuideViewabilityJudge judge;
  private final GuideViewabilitySnapshot snapshot;
  private final MeterRegistry meterRegistry;

  public GuideViewabilityResult find(GuideViewabilityQuery query) {
    List<Long> animeIds = query.animeIds();
    if (animeIds.isEmpty()) {
      return new GuideViewabilityResult(Map.of());
    }
    if (snapshot.isEnabled() && snapshot.isFilled()) {
      return new GuideViewabilityResult(snapshot.find(animeIds));
    }
    if (animeIds.size() > BATCH_KEY_LIMIT) {
      // 나눠 부르지 않는다. 목록이 페이지를 갖게 되면(ARCH-FDH-27 LD-3 되돌릴 조건) 한 페이지가 한도 안이라
      // 이 갈래는 저절로 사라진다 — 그 전까지 한도를 넘는 목록은 전부 «모름»으로 나간다.
      return unavailable(GuideViewabilitySignal.REASON_OVER_LIMIT, animeIds.size(), null);
    }

    Map<Long, Optional<Integer>> ceilings;
    try {
      // 저장소가 요청 조립 단계에서 동기로 던지는 경우도 같은 catch가 받는다.
      ceilings =
          viewRepository
              .findPublishedCeilings(animeIds)
              .orTimeout(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)
              .join();
    } catch (RuntimeException lookupFailed) {
      // join은 CompletionException으로 감싸 던진다 — 상한 초과는 cause가 TimeoutException이다.
      String reason =
          lookupFailed.getCause() instanceof TimeoutException
              ? GuideViewabilitySignal.REASON_TIMEOUT
              : GuideViewabilitySignal.REASON_DYNAMODB;
      return unavailable(reason, animeIds.size(), lookupFailed);
    }

    if (ceilings.size() < animeIds.size()) {
      log.warn(
          "작품 게시 상한 조회가 일부 키를 처리하지 못했습니다 — 그 작품은 판정 없이 내보냅니다: requested={}, answered={}",
          animeIds.size(),
          ceilings.size());
      GuideViewabilitySignal.increment(
          meterRegistry, GuideViewabilitySignal.REASON_UNPROCESSED, animeIds.size());
    }

    return new GuideViewabilityResult(judge.judge(ceilings));
  }

  private GuideViewabilityResult unavailable(String reason, int animeCount, Throwable cause) {
    log.warn(
        "작품의 가이드 열람 가능 여부를 판정하지 못했습니다 — 전부 판정 없이 내보냅니다: reason={}, animeCount={}",
        reason,
        animeCount,
        cause);
    GuideViewabilitySignal.increment(meterRegistry, reason, animeCount);
    return new GuideViewabilityResult(Map.of());
  }
}
