package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * 다섯 풀의 Hikari 설정이 프로퍼티로 실제로 바인딩되는가.
 *
 * <p>{@code DataSourceConfig}가 DataSource를 직접 만들어 Boot의 {@code spring.datasource.hikari.*} 바인딩이 물러난
 * 자리다. 바인딩이 빠지면 풀은 Hikari 기본값(최대 10·유휴 최소 10)으로 서고 기동은 그대로 성공한다 — 드러나는 곳은 운영 RDS의 연결 한도뿐이다.
 *
 * <p>DB 없이 돈다. 인자 없이 만든 HikariDataSource는 첫 {@code getConnection} 전까지 풀을 열지 않는다.
 */
class DataSourceConfigTest {

  private static final List<String> CROSS_DATA_SOURCES =
      List.of("coreDataSource", "guideGenDataSource", "cowatchDataSource");

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          // 실제 application.yaml 기본 문서를 읽는다 — 단언 대상이 그 파일의 값이다.
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
          .withUserConfiguration(DataSourceConfig.class)
          // 기본 문서는 자기 DB url을 비워 둔다(운영은 qa·prod 프로파일, 테스트는 컨테이너가 준다).
          .withPropertyValues("spring.datasource.url=jdbc:postgresql://localhost:5432/yris_admin");

  @Test
  @DisplayName("application.yaml 기본값이 네 풀에 실린다 — 자기 DB 5·1, 크로스 셋 3·0")
  void bindsPoolDefaultsFromApplicationYaml() {
    contextRunner.run(
        context -> {
          HikariDataSource admin = pool(context, "adminDataSource");
          assertThat(admin.getPoolName()).isEqualTo("admin");
          assertThat(admin.getMaximumPoolSize()).isEqualTo(5);
          assertThat(admin.getMinimumIdle()).isEqualTo(1);

          for (String name : CROSS_DATA_SOURCES) {
            HikariDataSource cross = pool(context, name);
            assertThat(cross.getMaximumPoolSize()).as(name).isEqualTo(3);
            // 생략하면 Hikari가 최대치로 맞춘다 — 0이 실렸는지까지 본다.
            assertThat(cross.getMinimumIdle()).as(name).isZero();
          }
        });
  }

  @Test
  @DisplayName("바인딩이 크로스 풀의 lazy를 덮지 않는다 — 자기 DB만 기동 시 즉시 실패")
  void keepsCrossPoolsLazy() {
    contextRunner.run(
        context -> {
          assertThat(pool(context, "adminDataSource").getInitializationFailTimeout()).isEqualTo(1);
          for (String name : CROSS_DATA_SOURCES) {
            assertThat(pool(context, name).getInitializationFailTimeout()).as(name).isEqualTo(-1);
          }
          assertThat(pool(context, "chatbotDataSource").getInitializationFailTimeout())
              .isEqualTo(-1);
        });
  }

  /** 챗봇 DB 풀은 챗봇 답변과 RDS를 나눠 쓰므로 따로 묶는다(SPEC-FDH-356-admin-api §7 작업 1, ARCH-FDH-356 §6 D-1). */
  @Test
  @DisplayName("챗봇 풀 — 최대 2·유휴 최소 0·읽기 전용(세션까지)·연결마다 3초 제한·연결 대기 3초")
  void bindsChatbotPoolGuards() {
    contextRunner.run(
        context -> {
          HikariDataSource chatbot = pool(context, "chatbotDataSource");
          assertThat(chatbot.getPoolName()).isEqualTo("chatbot");
          assertThat(chatbot.getMaximumPoolSize()).isEqualTo(2);
          assertThat(chatbot.getMinimumIdle()).isZero();
          assertThat(chatbot.isReadOnly()).isTrue();
          assertThat(chatbot.getDataSourceProperties()).containsEntry("readOnlyMode", "always");
          assertThat(chatbot.getConnectionInitSql()).isEqualTo("SET statement_timeout = '3s'");
          assertThat(chatbot.getConnectionTimeout()).isEqualTo(3_000);
          assertThat(chatbot.getJdbcUrl()).endsWith("/yris_chatbot");
        });
  }

  @Test
  @DisplayName("인프라 환경변수가 yaml 값을 덮는다 — 대시를 뺀 꼴(GUIDEGEN·MAXIMUMPOOLSIZE)")
  void environmentVariablesOverrideYaml() {
    contextRunner
        .withInitializer(
            context ->
                context
                    .getEnvironment()
                    .getPropertySources()
                    // 이름이 -systemEnvironment로 끝나야 Boot가 환경변수 표기(대문자·밑줄)로 읽는다.
                    .addFirst(
                        new SystemEnvironmentPropertySource(
                            "test-systemEnvironment",
                            Map.of(
                                "SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE", "8",
                                "YRIS_DATASOURCE_GUIDEGEN_HIKARI_MAXIMUMPOOLSIZE", "6",
                                "YRIS_DATASOURCE_COWATCH_HIKARI_MINIMUMIDLE", "1"))))
        .run(
            context -> {
              assertThat(pool(context, "adminDataSource").getMaximumPoolSize()).isEqualTo(8);
              assertThat(pool(context, "guideGenDataSource").getMaximumPoolSize()).isEqualTo(6);
              assertThat(pool(context, "cowatchDataSource").getMinimumIdle()).isEqualTo(1);
              assertThat(pool(context, "coreDataSource").getMaximumPoolSize()).isEqualTo(3);
            });
  }

  private static HikariDataSource pool(AssertableApplicationContext context, String beanName) {
    return context.getBean(beanName, HikariDataSource.class);
  }
}
