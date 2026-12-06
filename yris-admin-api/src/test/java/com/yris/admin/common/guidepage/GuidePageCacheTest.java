package com.yris.admin.common.guidepage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;
import software.amazon.awssdk.services.cloudfront.model.CloudFrontException;
import software.amazon.awssdk.services.cloudfront.model.CreateInvalidationRequest;

/**
 * 가이드 페이지 캐시 지우기 — 지우는 경로, 배포 ID가 빈 형태, 트랜잭션 안에서의 시점, 실패.
 *
 * <p>CloudFront는 실물로 부를 수 없어 클라이언트를 세운다. 트랜잭션 동기화는 스프링 트랜잭션 없이 동기화 장부만 열어 커밋 시점을 손으로 낸다.
 */
class GuidePageCacheTest {

  private static final String DISTRIBUTION = "E2EXAMPLE";

  private final CloudFrontClient cloudFrontClient = mock(CloudFrontClient.class);

  @AfterEach
  void closeSynchronization() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  @DisplayName("그 작품의 가이드 경로 아래를 ?lang= 판까지 한 줄로 지운다")
  void invalidatesTheAnimeGuidePaths() {
    new GuidePageCache(cloudFrontClient, DISTRIBUTION).invalidate(21);

    CreateInvalidationRequest request = sentRequest();
    assertThat(request.distributionId()).isEqualTo(DISTRIBUTION);
    assertThat(request.invalidationBatch().paths().items()).containsExactly("/anime/21/guide/*");
    assertThat(request.invalidationBatch().paths().quantity()).isEqualTo(1);
    assertThat(request.invalidationBatch().callerReference()).isNotBlank();
  }

  @Test
  @DisplayName("요청마다 다른 호출 참조를 단다 — 같으면 CloudFront가 앞 요청의 재전송으로 본다")
  void callerReferenceDiffersPerCall() {
    GuidePageCache cache = new GuidePageCache(cloudFrontClient, DISTRIBUTION);
    cache.invalidate(21);
    cache.invalidate(21);

    ArgumentCaptor<CreateInvalidationRequest> requests =
        ArgumentCaptor.forClass(CreateInvalidationRequest.class);
    verify(cloudFrontClient, org.mockito.Mockito.times(2)).createInvalidation(requests.capture());
    List<String> references =
        requests.getAllValues().stream()
            .map(request -> request.invalidationBatch().callerReference())
            .toList();
    assertThat(references).doesNotHaveDuplicates();
  }

  @Test
  @DisplayName("배포 ID가 비면 아무것도 부르지 않는다")
  void blankDistributionDoesNothing() {
    new GuidePageCache(cloudFrontClient, "").invalidate(21);

    verify(cloudFrontClient, never()).createInvalidation(any(CreateInvalidationRequest.class));
  }

  @Test
  @DisplayName("트랜잭션 안에서 부르면 커밋 뒤에 지우고, 롤백되면 지우지 않는다")
  void waitsForCommit() {
    GuidePageCache cache = new GuidePageCache(cloudFrontClient, DISTRIBUTION);

    TransactionSynchronizationManager.initSynchronization();
    cache.invalidate(21);
    verify(cloudFrontClient, never()).createInvalidation(any(CreateInvalidationRequest.class));
    List<TransactionSynchronization> rolledBack =
        TransactionSynchronizationManager.getSynchronizations();
    rolledBack.forEach(
        synchronization ->
            synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
    TransactionSynchronizationManager.clearSynchronization();
    verify(cloudFrontClient, never()).createInvalidation(any(CreateInvalidationRequest.class));

    TransactionSynchronizationManager.initSynchronization();
    cache.invalidate(21);
    TransactionSynchronizationManager.getSynchronizations()
        .forEach(TransactionSynchronization::afterCommit);

    assertThat(sentRequest().invalidationBatch().paths().items())
        .containsExactly("/anime/21/guide/*");
  }

  @Test
  @DisplayName("CloudFront가 거절해도 던지지 않는다 — 캐시는 한 시간 안에 저절로 바뀐다")
  void failureIsSwallowed() {
    when(cloudFrontClient.createInvalidation(any(CreateInvalidationRequest.class)))
        .thenThrow(CloudFrontException.builder().message("권한 없음").build());

    assertThatCode(() -> new GuidePageCache(cloudFrontClient, DISTRIBUTION).invalidate(21))
        .doesNotThrowAnyException();
  }

  private CreateInvalidationRequest sentRequest() {
    ArgumentCaptor<CreateInvalidationRequest> request =
        ArgumentCaptor.forClass(CreateInvalidationRequest.class);
    verify(cloudFrontClient).createInvalidation(request.capture());
    return request.getValue();
  }
}
