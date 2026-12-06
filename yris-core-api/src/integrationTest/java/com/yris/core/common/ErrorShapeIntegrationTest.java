package com.yris.core.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.exception.ErrorCode;
import com.yris.core.support.DynamoDbTestcontainersConfiguration;
import com.yris.core.testsupport.PostgresSpringBootTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 오류 응답의 모양 — 상태와 {@code type} 이 서로 맞는가.
 *
 * <p>여기 있는 케이스는 어느 도메인의 것도 아니다. 오류 어드바이스가 <b>전 엔드포인트가 지나는 한 자리</b>라, 도메인 테스트 안에 두면 그 도메인을 지울 때 함께
 * 사라진다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(DynamoDbTestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE
    })
class ErrorShapeIntegrationTest {

  @Autowired private MockMvcTester mockMvc;

  /**
   * 없는 경로의 404 에 {@code invalid-request} 가 실리면 안 된다.
   *
   * <p>그 슬러그는 카탈로그가 400 이라고 선언한 코드다. 404 본문에 실리면 상태와 코드가 어긋나고, 화면은 「보낸 값이 틀렸다」는 문구를 띄운다 — 실제로는 부르는
   * 주소가 틀린 것이라 사용자가 고칠 수 있는 것이 없다.
   */
  @Test
  @DisplayName("없는 경로는 404이고 그 본문에 400용 오류 코드가 실리지 않는다")
  void unknownPathDoesNotCarryInvalidRequest() {
    // 코드가 아예 없는 것도 통과다 — 카탈로그에 「경로 없음」 자리가 없고, 화면은 모르는 코드를
    // 공통 일시 오류로 떨어뜨린다. 막는 것은 400 짜리 코드가 404 에 실리는 조합 하나다.
    assertThat(mockMvc.get().uri("/v1/no-such-endpoint"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .body()
        .asString()
        .doesNotContain(ErrorCode.INVALID_REQUEST.getSlug());
  }

  /** 형식 위반은 400 이고 카탈로그 슬러그가 실린다 — 위 케이스가 이 동작까지 걷어내지 않았는지 함께 본다. */
  @Test
  @DisplayName("형식 위반은 400이고 본문에 카탈로그 슬러그가 실린다")
  void malformedRequestCarriesInvalidRequest() {
    assertThat(mockMvc.get().uri("/v1/anime/not-a-number/guide"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo(ErrorCode.INVALID_REQUEST.getSlug());
  }
}
