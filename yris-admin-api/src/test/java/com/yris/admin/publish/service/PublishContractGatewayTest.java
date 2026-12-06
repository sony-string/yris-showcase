package com.yris.admin.publish.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import com.yris.admin.crossdb.guidegen.repository.PromotionQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import com.yris.admin.publish.exception.PublishException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 표면 장애가 <strong>502로만</strong> 나가는지 본다.
 *
 * <p>막으려는 실패 모드는 «장애가 4xx로 새는 것»이다. 저장소 예외를 그대로 흘리면 전역 어드바이스가 Spring 4xx 경로에서 {@code type}을 {@code
 * invalid-request}로 덮을 수 있고(ARCH-FDH-146 §5.1 경고), 그러면 서버 쪽 장애를 만난 어드민이 자기 요청을 고치려 든다 — 고쳐도 낫지 않는다.
 *
 * <p>실제 DB로는 이 상태를 만들 수 없다(연결을 끊으면 테스트 전체가 함께 넘어간다). 협력자를 세워 그 갈래만 정확히 만든다.
 */
class PublishContractGatewayTest {

  private AnimeMetaViewRepository animeMetaViewRepository;
  private ReviewQueueViewRepository reviewQueueViewRepository;
  private PromotionQueueViewRepository promotionQueueViewRepository;
  private ViewVersionsViewRepository viewVersionsViewRepository;
  private JdbcClient guideGenJdbcClient;
  private PublishContractGateway gateway;

  @BeforeEach
  void setUp() {
    animeMetaViewRepository = mock(AnimeMetaViewRepository.class);
    reviewQueueViewRepository = mock(ReviewQueueViewRepository.class);
    promotionQueueViewRepository = mock(PromotionQueueViewRepository.class);
    viewVersionsViewRepository = mock(ViewVersionsViewRepository.class);
    guideGenJdbcClient = mock(JdbcClient.class);
    gateway =
        new PublishContractGateway(
            guideGenJdbcClient,
            animeMetaViewRepository,
            reviewQueueViewRepository,
            promotionQueueViewRepository,
            viewVersionsViewRepository,
            new ObjectMapper());
  }

  @Test
  @DisplayName("뷰 조회 장애는 502 contract-unavailable이다")
  void viewQueryFailureBecomesBadGateway() {
    when(reviewQueueViewRepository.findByAnimeIdAndBoundaryN(anyLong(), anyInt()))
        .thenThrow(new QueryTimeoutException("계약 뷰 조회 타임아웃"));

    PublishException failure = failureOf(() -> gateway.findReviewQueue(21, 12));

    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
    assertThat(failure.getErrorCode().getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
    assertThat(failure.getErrorCode().getSlug()).isEqualTo("contract-unavailable");
  }

  @Test
  @DisplayName("승격 큐 조회 장애도 같은 슬러그로 접힌다")
  void promotionQueueFailureBecomesBadGateway() {
    when(promotionQueueViewRepository.findByAnimeIdAndBoundaryN(anyLong(), anyInt()))
        .thenThrow(new QueryTimeoutException("계약 뷰 조회 타임아웃"));

    assertThat(failureOf(() -> gateway.findPromotionQueue(21, 12)).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
  }

  @Test
  @DisplayName("전이 함수 호출 장애도 502이고 400으로 새지 않는다")
  void markingFailureBecomesBadGateway() {
    when(guideGenJdbcClient.sql(any(String.class)))
        .thenThrow(new QueryTimeoutException("계약 함수 호출 타임아웃"));

    PublishException failure =
        failureOf(
            () -> gateway.markPublished(new ViewKey(21, 12, "ko", "episode-summary"), "publisher"));

    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
    assertThat(failure.getErrorCode()).isNotEqualTo(ErrorCode.INVALID_REQUEST);
  }

  /** 등록 전용 슬러그를 재사용하지 않는다 — 문자열 자체가 «등록이 안 됐다»를 말한다. */
  @Test
  @DisplayName("등록 계약 전용 슬러그를 재사용하지 않는다")
  void doesNotReuseTheRegistrationSlug() {
    when(reviewQueueViewRepository.findByAnimeIdAndBoundaryN(anyLong(), anyInt()))
        .thenThrow(new QueryTimeoutException("계약 뷰 조회 타임아웃"));

    assertThat(failureOf(() -> gateway.findReviewQueue(21, 12)).getErrorCode())
        .isNotEqualTo(ErrorCode.REGISTRATION_CONTRACT_UNAVAILABLE);
  }

  private static PublishException failureOf(Runnable call) {
    try {
      call.run();
    } catch (PublishException failure) {
      return failure;
    }
    throw new AssertionError("계약 호출이 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }
}
