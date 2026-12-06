package com.yris.cowatch.schedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

class SchedulePropertiesTest {

  @Test
  @DisplayName("기본 설정 파일의 편성표 시간 값이 계약 기본값(5분·1시간 5분·1시간·3시간)으로 묶인다 — 단위 테스트가 쓰는 값과 같다")
  void bindsContractDefaults() throws IOException {
    var sources =
        new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yaml"));

    ScheduleProperties properties =
        new Binder(ConfigurationPropertySources.from(sources))
            .bind("yris.schedule", ScheduleProperties.class)
            .get();

    assertThat(properties).isEqualTo(ScheduleServiceTest.PROPERTIES);
  }
}
