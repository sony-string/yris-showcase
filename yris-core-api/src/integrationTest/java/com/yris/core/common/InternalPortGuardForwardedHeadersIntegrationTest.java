package com.yris.core.common;

import static com.yris.core.support.RawHttp.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.TestcontainersConfiguration;
import com.yris.core.support.RawHttp.RawResponse;
import com.yris.core.users.service.UserProfileService;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.TestSocketUtils;

/**
 * 전달 헤더 처리를 켠 배포에서도 포트 판정이 헤더에 흔들리지 않는지.
 *
 * <p>{@code server.forward-headers-strategy=framework}면 요청이 전달 헤더 필터로 감싸이고, 감싼 요청의 로컬 포트는 클라이언트가 보낸
 * {@code Forwarded: by=<host>:<port>}의 포트가 된다. 지금 설정에는 없지만 환경 변수 한 줄로 켜지는 값이라, 그 상태의 컨텍스트를 따로 띄워 공개
 * 포트의 내부 API가 여전히 없는 경로로 끝나는지 본다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "server.forward-headers-strategy=framework"
    })
class InternalPortGuardForwardedHeadersIntegrationTest {

  private static final int INTERNAL_PORT = TestSocketUtils.findAvailableTcpPort();

  @DynamicPropertySource
  static void internalPort(DynamicPropertyRegistry registry) {
    registry.add("yris.internal-api.port", () -> INTERNAL_PORT);
  }

  @LocalServerPort private int publicPort;

  @MockitoSpyBean private UserProfileService userProfileService;

  @Test
  @DisplayName("Forwarded by 헤더로 내부 포트를 사칭해도 공개 포트의 내부 API는 404다")
  void ignoresForwardedByPort() throws IOException {
    RawResponse response =
        send(
            publicPort,
            "GET /v1/internal/users/profiles?ids=" + UUID.randomUUID(),
            "Forwarded: by=127.0.0.1:" + INTERNAL_PORT);

    assertThat(response.status()).isEqualTo(404);
    assertThat(response.bodyText())
        .isEqualTo(
            "{\"detail\":\"No static resource v1/internal/users/profiles.\","
                + "\"instance\":\"/v1/internal/users/profiles\",\"status\":404,\"title\":\"Not Found\"}");
    then(userProfileService).should(never()).findDisplayNames(any());
  }
}
