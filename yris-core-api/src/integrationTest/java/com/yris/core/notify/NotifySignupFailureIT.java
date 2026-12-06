package com.yris.core.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import com.yris.core.notify.repository.NotifySubscriptionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 케이스 12 — DB 처리 예외가 RFC 9457 ProblemDetail 5xx로 접힌다.
 *
 * <p>리포지토리를 모킹해 실패를 주입한다 — 실 DB를 죽이는 방식은 같은 컨테이너를 공유하는 다른 테스트까지 끌고 넘어진다. 모킹이 리포지토리 계층이라 "저장 없음"은
 * 구성상 자명하고, 이 테스트가 실제로 지키는 것은 <strong>실패 응답의 형식</strong>이다 — 캐치올 어드바이스가 없으면 Spring 기본 에러
 * 바디(timestamp·status·error)로 새어 실패 형식이 두 벌이 된다.
 *
 * <p>{@code @MockitoBean}이 컨텍스트 캐시 키를 가르므로 이 클래스는 별도 컨텍스트를 부팅한다 — 그래서 케이스 1~11과 클래스를 분리했다(공유 컨텍스트를
 * 오염시키지 않는 비용이 부팅 한 번이다).
 */
@NotifyIntegrationTest
class NotifySignupFailureIT {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NotifySubscriptionRepository repository;

  @Test
  @DisplayName("DB 처리 예외는 5xx ProblemDetail로 응답한다")
  void databaseFailureYieldsProblemDetail() {
    doThrow(new DataAccessResourceFailureException("connection refused"))
        .when(repository)
        .upsert(anyString(), anyString());

    MvcTestResult result =
        mvc.post()
            .uri("/v1/notify-signups")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"fan@example.com\"}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(500);
    assertThat(result).bodyJson().doesNotHavePath("$.detail");
  }
}
