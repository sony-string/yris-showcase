package com.yris.core.users.controller.local;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 시험 주소는 로컬 프로필에서만 생긴다 — 로컬 프로필을 켜지 않은 슬라이스에서는 컨트롤러를 지목해도 빈이 없고 주소는 404다.
 *
 * <p>같은 소스셋의 다른 슬라이스·테스트 컨텍스트가 이 컨트롤러를 끌어오지 않는다는 뜻이다. 켰을 때 생기는 쪽은 {@link
 * LocalNicknameModerationControllerTest}가 본다. 판정기 mock을 두지 않는 것도 의도다 — 빈이 생기려 했다면 협력자가 없어 컨텍스트부터
 * 깨진다.
 */
@WebMvcTest(LocalNicknameModerationController.class)
class LocalNicknameModerationProfileTest {

  @Autowired private ApplicationContext context;
  @Autowired private MockMvcTester mvc;

  @Test
  @DisplayName("로컬 프로필이 없으면 빈이 없고 주소는 404다")
  void absentWithoutLocalProfile() {
    assertThat(context.getBeanNamesForType(LocalNicknameModerationController.class)).isEmpty();
    assertThat(
            mvc.post()
                .uri(LocalNicknameModerationController.PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"아리스\"}")
                .exchange())
        .hasStatus(HttpStatus.NOT_FOUND);
  }
}
