package com.yris.admin.common.guidepage;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.cloudfront.model.CreateInvalidationRequest;
import software.amazon.awssdk.services.cloudfront.model.InvalidationBatch;
import software.amazon.awssdk.services.cloudfront.model.Paths;

/**
 * 사용자 웹의 가이드 페이지 캐시 지우기 — 가이드 페이지에 실리는 것이 바뀐 작품의 {@code /anime/{작품}/guide/*}를 CloudFront에서 지운다.
 *
 * <p>부르는 곳: 블록·메타 게시, 작품·회차 공개 변경, 블록 노출 구성 변경, 작품 제목 저장, 커버 업로드. 블록 구성은 본문에, 제목은 머리와 본문에, 커버는 공유
 * 미리보기 이미지에 실린다.
 *
 * <p>가이드 페이지 첫 HTML은 core-api가 게시본으로 만들고 CloudFront가 한 시간 둔다. 지우지 않으면 방금 게시한 회차가 한 시간 동안 「준비 중」·검색
 * 제외로 나가고, 숨긴 작품·회차의 본문이 한 시간 동안 남는다. 끝의 {@code *}가 경로 아래 전부와 {@code ?lang=} 판을 함께 지운다.
 *
 * <p><strong>실패를 던지지 않는다.</strong> 부르는 쪽의 변경은 이미 끝났고, 지우지 못한 캐시는 한 시간 안에 저절로 바뀐다 — 그 한 시간 때문에 끝난 일을
 * 실패로 돌려보내지 않는다.
 *
 * <p><strong>트랜잭션 안에서 부르면 커밋 뒤에 지운다.</strong> 커밋 전에 지우면 CloudFront가 바로 다시 받아 간 페이지가 바뀌기 전 상태로 한 시간
 * 남을 수 있다. 롤백되면 지우지 않는다.
 *
 * <p>배포 ID가 비면 아무것도 하지 않는다 — 로컬·테스트가 그 형태다.
 */
@Component
public class GuidePageCache {

  private static final Logger LOG = LoggerFactory.getLogger(GuidePageCache.class);

  private final CloudFrontClient cloudFrontClient;
  private final String distributionId;

  public GuidePageCache(
      CloudFrontClient cloudFrontClient,
      @Value("${yris.guide-web.distribution-id:}") String distributionId) {
    this.cloudFrontClient = cloudFrontClient;
    this.distributionId = distributionId;
  }

  public void invalidate(long animeId) {
    if (distributionId.isBlank()) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              send(animeId);
            }
          });
      return;
    }
    send(animeId);
  }

  private void send(long animeId) {
    String path = pathOf(animeId);
    try {
      cloudFrontClient.createInvalidation(
          CreateInvalidationRequest.builder()
              .distributionId(distributionId)
              .invalidationBatch(
                  InvalidationBatch.builder()
                      // 요청마다 달라야 새 지우기로 받는다 — 같은 값이면 앞 요청의 재전송으로 본다.
                      .callerReference(UUID.randomUUID().toString())
                      .paths(Paths.builder().quantity(1).items(path).build())
                      .build())
              .build());
    } catch (RuntimeException invalidationFailed) {
      LOG.warn(
          "가이드 페이지 캐시를 지우지 못했습니다 — 한 시간 안에 저절로 바뀝니다: animeId={}, path={}",
          animeId,
          path,
          invalidationFailed);
    }
  }

  static String pathOf(long animeId) {
    return "/anime/%d/guide/*".formatted(animeId);
  }
}
