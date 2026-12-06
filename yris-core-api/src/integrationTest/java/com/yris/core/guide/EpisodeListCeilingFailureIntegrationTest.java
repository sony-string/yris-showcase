package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.yris.core.support.GuideIntegrationTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * 회차 목록 — 게시 상한 조회 실패 (SPEC-FDH-112-web §4 케이스 73 · §2.11 4 · §3.8).
 *
 * <p>DynamoDB 컨테이너를 죽이는 대신 리포지토리를 스파이로 감싸 실패를 주입한다 — 컨테이너는 JVM 공유라 죽이면 다른 테스트까지 넘어진다. 실패는 두 모양이다:
 * GetItem future가 예외로 끝나는 경우(서비스의 {@code join}에서 {@code CompletionException})와 요청 조립 단계에서 동기로 던지는
 * 경우.
 *
 * <p>스파이({@code viewRepository})는 {@link GuideIntegrationTestSupport}에 있다. 여기 두면 컨텍스트가 하나 더 떠 테스트
 * DB 커넥션 한도를 넘기 때문이다.
 */
class EpisodeListCeilingFailureIntegrationTest extends GuideIntegrationTestSupport {

  @Autowired private MeterRegistry meterRegistry;

  @Test
  @DisplayName(
      "케이스 73 — GetItem이 예외로 끝나면 200·목록 정상·publishedCeiling null이고 지표 reason:dynamodb가 오른다")
  void case73FailedFuture() {
    views.putMeta(frieren, 14);
    doReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()))
        .when(viewRepository)
        .findPublishedCeiling(anyLong());
    double before = ceilingUnavailableCount();

    assertCeilingNullWithList(getEpisodes());

    assertThat(ceilingUnavailableCount()).isEqualTo(before + 1);
  }

  @Test
  @DisplayName("케이스 73 — 요청 조립 단계에서 동기로 던져도 같은 결과다(200·null·reason:dynamodb)")
  void case73SynchronousThrow() {
    doThrow(DynamoDbException.builder().message("bad request").build())
        .when(viewRepository)
        .findPublishedCeiling(anyLong());
    double before = ceilingUnavailableCount();

    assertCeilingNullWithList(getEpisodes());

    assertThat(ceilingUnavailableCount()).isEqualTo(before + 1);
  }

  private MvcTestResult getEpisodes() {
    return mvc.get().uri("/v1/anime/{animeId}/episodes", frieren).param("lang", "ko").exchange();
  }

  private static void assertCeilingNullWithList(MvcTestResult result) {
    result
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.publishedCeiling", ceiling -> ceiling.assertThat().isNull())
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(2))
        .hasPathSatisfying(
            "$.seasons[0].episodes.length()",
            episodes -> episodes.assertThat().isEqualTo(EPISODES_PER_SEASON));
  }

  private double ceilingUnavailableCount() {
    var counter =
        meterRegistry.find("yris.guide.ceiling.unavailable").tag("reason", "dynamodb").counter();
    return counter == null ? 0 : counter.count();
  }
}
