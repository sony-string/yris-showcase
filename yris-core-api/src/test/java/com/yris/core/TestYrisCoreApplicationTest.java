package com.yris.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * 로컬 실행 진입점의 닉네임 판정 스위치 — 키({@code OPENAI_API_KEY})가 있을 때만 켠다(SPEC-FDH-327-api §3.5, 케이스 57). 켠 채
 * 키가 비면 서버가 뜨지 않으므로, 키 없는 로컬 실행은 스위치가 꺼진 채 떠야 한다. 꺼진 판정기의 {@code /config}가 {@code ai.active=false}인
 * 것은 시험 주소 테스트({@code LocalNicknameModerationControllerTest})가 본다.
 */
class TestYrisCoreApplicationTest {

  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @NullSource
  @ValueSource(strings = {"", "   "})
  @DisplayName("키가 없거나 비면 스위치를 켜는 인자를 더하지 않는다")
  void keepsSwitchOffWithoutKey(String key) {
    String[] args = {"--server.port=8080"};

    assertThat(TestYrisCoreApplication.argsWith(args, key)).containsExactly("--server.port=8080");
  }

  @Test
  @DisplayName("키가 있으면 스위치를 켜는 인자를 더한다")
  void turnsSwitchOnWithKey() {
    String[] args = {"--server.port=8080"};

    assertThat(TestYrisCoreApplication.argsWith(args, "sk-local"))
        .containsExactly("--server.port=8080", "--yris.users.nickname-ai.enabled=true");
  }

  @Test
  @DisplayName("local 프로필 설정은 닉네임 판정 스위치를 켜지 않는다 — 켜는 자리는 진입점 하나다")
  void localProfileDoesNotTurnSwitchOn() throws IOException {
    List<PropertySource<?>> documents =
        new YamlPropertySourceLoader()
            .load("application-local", new ClassPathResource("application-local.yaml"));

    assertThat(documents)
        .noneMatch(document -> document.containsProperty("yris.users.nickname-ai.enabled"));
  }
}
