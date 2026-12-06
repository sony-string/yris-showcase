package com.yris.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * actuator 노출 범위 — ALB 헬스체크가 부르는 {@code /actuator/health}만 열려 있다.
 *
 * <p>헬스는 앱이 살아 있는지만 본다(Redis·DB 상태를 합치지 않는다 — 그 확인은 방 담당 헬스 테스트).
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class HealthEndpointIntegrationTest {

  @Autowired private MockMvcTester mockMvc;

  @Test
  @DisplayName("/actuator/health는 200이다")
  void healthIsUp() {
    assertThat(mockMvc.get().uri("/actuator/health"))
        .hasStatus(HttpStatus.OK)
        .bodyJson()
        .extractingPath("$.status")
        .isEqualTo("UP");
  }

  @ParameterizedTest(name = "{0}은 404다")
  @ValueSource(
      strings = {"/actuator/info", "/actuator/env", "/actuator/beans", "/actuator/metrics"})
  @DisplayName("health 밖의 actuator 경로는 노출하지 않는다")
  void otherActuatorPathsAreNotExposed(String path) {
    assertThat(mockMvc.get().uri(path)).hasStatus(HttpStatus.NOT_FOUND);
  }
}
