package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.metrics.micrometer.MicrometerMetricsTrackerFactory;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.metrics.DataSourcePoolMetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * 직접 만든 풀 다섯 벌에도 커넥션 풀 지표가 붙는가.
 *
 * <p>{@code DataSourceConfig}가 DataSource를 직접 만들어 Boot의 DataSource 오토컨피그가 물러난 자리라, 풀 지표 배선이 같이 빠졌는지
 * 따로 본다. 빠지면 기동은 그대로 성공하고 Datadog에 풀 지표가 오지 않을 뿐이다.
 *
 * <p>DB 없이 돈다. 수집기는 풀이 열렸든 아니든 꽂힌다 — 열려 있으면 그 자리에서, 아니면 풀이 처음 열릴 때 지표를 단다(크로스 DB 세 벌은 첫 사용 때).
 */
class DataSourcePoolMetricsTest {

  private static final List<String> DATA_SOURCES =
      List.of(
          "adminDataSource",
          "coreDataSource",
          "guideGenDataSource",
          "cowatchDataSource",
          "chatbotDataSource");

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withConfiguration(
              AutoConfigurations.of(
                  ConfigurationPropertiesAutoConfiguration.class,
                  MetricsAutoConfiguration.class,
                  SimpleMetricsExportAutoConfiguration.class,
                  DataSourcePoolMetricsAutoConfiguration.class))
          .withUserConfiguration(DataSourceConfig.class)
          .withPropertyValues("spring.datasource.url=jdbc:postgresql://localhost:5432/yris_admin");

  @Test
  @DisplayName(
      "다섯 풀 모두 Micrometer 지표 수집기를 단다 — 태그 pool은 풀 이름(admin·core·guide-gen·cowatch·chatbot)")
  void everyPoolReportsToMicrometer() {
    contextRunner.run(
        context -> {
          for (String name : DATA_SOURCES) {
            HikariDataSource dataSource = context.getBean(name, HikariDataSource.class);
            assertThat(dataSource.getMetricsTrackerFactory())
                .as(name)
                .isInstanceOf(MicrometerMetricsTrackerFactory.class);
          }
          assertThat(
                  DATA_SOURCES.stream()
                      .map(name -> context.getBean(name, HikariDataSource.class).getPoolName()))
              .containsExactly("admin", "core", "guide-gen", "cowatch", "chatbot");
        });
  }
}
