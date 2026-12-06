package com.yris.core.guide.service;

import com.yris.core.guide.repository.GuideViewRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

/**
 * 가이드 게시본 저장소(DynamoDB) 연결 예열 — 서버가 요청을 받기 전에 저장소를 몇 번 읽어 둔다.
 *
 * <p>새 서버의 첫 저장소 호출은 자격 증명 받기·TLS 연결·SDK 첫 실행을 떠안아 몇 초가 걸린다. 그 호출이 사용자 요청이면 작품 목록의 열람 가능 여부 판정이 대기
 * 상한을 넘겨 «모름»으로 나간다. 그래서 그 비용을 기동 단계로 옮긴다.
 *
 * <p>{@link ApplicationRunner}로 두는 이유: 러너가 끝나야 준비 상태가 「요청 받음」으로 바뀐다. 컨테이너 상태 확인({@code
 * /actuator/health/readiness})과 로드 밸런서 상태 확인({@code /actuator/health}) 모두 그 전까지 503이라, 예열이 끝나기 전에는
 * 요청이 들어오지 않는다.
 *
 * <p><b>예열은 기동을 막지 않는다.</b> 저장소가 실패하거나 늦으면 경고만 남기고 넘어간다. 예열이 없어도 목록은 «모름»으로 서고, 저장소 장애가 배포 실패로 번지면
 * 안 된다.
 */
@Slf4j
@Service
@Order(GuideStoreWarmup.ORDER)
public class GuideStoreWarmup implements ApplicationRunner {

  /** 기동 러너 사이의 순서 — 연결을 먼저 맺고, 그 연결로 판정 사본을 채운다. */
  static final int ORDER = 0;

  /** 예열 호출 횟수 — 첫 호출이 준비 비용을 떠안고, 뒤 호출로 준비가 끝났는지 기록에 남긴다. */
  static final int ATTEMPTS = 3;

  /** 게시 이력이 있을 수 없는 작품 번호 — 없는 키를 읽으므로 저장소에 남는 것이 없다. */
  static final long PROBE_ANIME_ID = 0L;

  private final GuideViewRepository viewRepository;
  private final boolean enabled;
  private final Duration attemptLimit;

  public GuideStoreWarmup(
      GuideViewRepository viewRepository,
      @Value("${yris.dynamodb.warmup.enabled:false}") boolean enabled,
      @Value("${yris.dynamodb.warmup.attempt-limit:PT10S}") Duration attemptLimit) {
    this.viewRepository = viewRepository;
    this.enabled = enabled;
    this.attemptLimit = attemptLimit;
  }

  @Override
  public void run(ApplicationArguments args) {
    if (!enabled) {
      return;
    }
    List<Long> elapsedMillis = new ArrayList<>(ATTEMPTS);
    for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
      long startedAt = System.nanoTime();
      try {
        viewRepository
            .findPublishedCeilings(List.of(PROBE_ANIME_ID))
            .orTimeout(attemptLimit.toMillis(), TimeUnit.MILLISECONDS)
            .join();
      } catch (RuntimeException failed) {
        log.warn(
            "가이드 게시본 저장소 연결 예열에 실패했습니다 — 예열 없이 기동을 계속합니다: attempt={}, elapsedMs={}",
            attempt,
            elapsedMillis,
            failed);
        return;
      }
      elapsedMillis.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
    }
    log.info("가이드 게시본 저장소 연결 예열을 마쳤습니다: elapsedMs={}", elapsedMillis);
  }
}
