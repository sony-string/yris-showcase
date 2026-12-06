package com.yris.cowatch.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 오류 응답의 모양 — 상태와 {@code type}이 서로 맞는가.
 *
 * <p>어느 도메인의 것도 아니라 여기 둔다. 오류 advice는 전 엔드포인트가 지나는 한 자리라, 도메인 테스트 안에 두면 그 도메인을 지울 때 함께 사라진다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ErrorShapeIntegrationTest {

  @Autowired private MockMvcTester mockMvc;

  @Test
  @DisplayName("본문이 JSON이 아니면 400이고 type은 invalid-request다")
  void unreadableBodyIsInvalidRequest() {
    assertThat(
            mockMvc
                .post()
                .uri("/v1/rooms")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(UUID.randomUUID()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }

  @Test
  @DisplayName("없는 경로는 404이고 그 본문에 400용 invalid-request가 실리지 않는다")
  void unknownPathDoesNotCarryInvalidRequest() {
    assertThat(mockMvc.get().uri("/v1/no-such-endpoint"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .body()
        .asString()
        .doesNotContain("invalid-request");
  }
}
