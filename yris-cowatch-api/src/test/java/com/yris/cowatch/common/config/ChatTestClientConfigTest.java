package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * stub 프로파일이 꺼지면 테스트 클라이언트 페이지가 없다. 파일이 Spring 기본 정적 위치에 들어가도 여기서 걸린다.
 *
 * <p>stub에서 서빙되는 쪽은 {@code ChatTestClientIntegrationTest}가 본다.
 */
@WebMvcTest(controllers = ChatTestClientConfig.class)
class ChatTestClientConfigTest {

  @Autowired private MockMvcTester mvc;

  @ParameterizedTest(name = "{0}은 404다")
  @DisplayName("stub 프로파일 밖에서는 테스트 클라이언트 경로를 열지 않는다")
  @ValueSource(
      strings = {"/stub/chat-test/", "/stub/chat-test/index.html", "/stub/chat-test/app.js"})
  void hiddenWithoutStubProfile(String path) {
    assertThat(mvc.get().uri(path)).hasStatus(HttpStatus.NOT_FOUND);
  }
}
