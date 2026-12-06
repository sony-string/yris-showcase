package com.yris.cowatch.presence.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class RoomClosePropertiesTest {

  private static RoomCloseProperties bindDefaults() throws IOException {
    var sources =
        new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yaml"));
    return new Binder(ConfigurationPropertySources.from(sources))
        .bind("yris.presence", RoomCloseProperties.class)
        .get();
  }

  @Test
  @DisplayName("기본 설정 파일의 1분 대조·종료 실행기·회차 완료 재시도 값이 그대로 묶인다")
  void bindsDefaults() throws IOException {
    RoomCloseProperties properties = bindDefaults();

    assertThat(properties.reconcile())
        .isEqualTo(
            new RoomCloseProperties.Reconcile(
                true,
                Duration.ofSeconds(60),
                Duration.ofSeconds(30),
                Duration.ofSeconds(60),
                Duration.ofSeconds(10),
                500));
    assertThat(properties.roomClose().executor())
        .isEqualTo(new RoomCloseProperties.Executor(2, 1000));
    assertThat(properties.episodeCompleted().retryDelays())
        .containsExactlyElementsOf(
            List.of(Duration.ofMillis(200), Duration.ofSeconds(1), Duration.ofSeconds(3)));
  }
}
