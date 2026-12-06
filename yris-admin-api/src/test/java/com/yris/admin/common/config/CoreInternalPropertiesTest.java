package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.validation.FieldError;

/**
 * core 내부 주소 설정(SPEC-FDH-336-admin-be §3.8) — 비었거나 절대 http(s) 주소가 아니면 기동이 실패한다. cowatch-api {@code
 * CorePropertiesTest} 꼴.
 */
class CoreInternalPropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          // 실행 기계의 env 를 걷는다 — env YRIS_CORE_INTERNAL_BASE_URL 이 있으면 느슨한 바인딩이 그것을
          // yris.core.internal-base-url 에 바로 묶어 「값 없음」 같은 케이스가 기계마다 달라진다.
          .withInitializer(
              context ->
                  context
                      .getEnvironment()
                      .getPropertySources()
                      .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
          .withUserConfiguration(Enabled.class);

  @Test
  @DisplayName("케이스 67 — 값이 아예 없으면 기동이 실패한다")
  void rejectsMissingAddress() {
    runner.run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"", "core-api:8081"})
  @DisplayName("케이스 67 — 빈 값·스킴 없는 값이면 기동이 실패한다")
  void rejectsInvalidAddress(String value) {
    runner
        .withPropertyValues("yris.core.internal-base-url=" + value)
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  @DisplayName("케이스 67 — http://localhost:8081 이면 뜬다")
  void acceptsAbsoluteAddress() {
    runner
        .withPropertyValues("yris.core.internal-base-url=http://localhost:8081")
        .run(
            context ->
                assertThat(context.getBean(CoreInternalProperties.class).internalBaseUrl())
                    .isEqualTo("http://localhost:8081"));
  }

  @Test
  @DisplayName(
      "케이스 68 — application.yaml qa·prod 문서의 internal-base-url 은 기본값 없는 env, yris.core.base-url 키는 0건")
  void cloudProfileHasNoDefault() throws IOException {
    List<PropertySource<?>> documents = documents();

    PropertySource<?> cloud = cloudDocument(documents);
    assertThat(String.valueOf(cloud.getProperty("yris.core.internal-base-url")))
        .isEqualTo("${YRIS_CORE_INTERNAL_BASE_URL}");
    assertThat(documents)
        .allSatisfy(
            doc ->
                assertThat(((EnumerablePropertySource<?>) doc).getPropertyNames())
                    .doesNotContain("yris.core.base-url"));
  }

  @Test
  @DisplayName(
      "케이스 67·68 보강 — 실제 qa·prod 값에서 env 가 없으면 기동 실패: 풀리지 않은 자리 표시자가 글자 그대로 묶여 @Pattern 이 거절")
  void cloudProfileFailsWithoutEnv() throws IOException {
    PropertySource<?> cloud = cloudDocument(documents());

    runner
        .withInitializer(context -> onlyCloudDocument(context.getEnvironment(), cloud))
        .run(
            context -> {
              assertThat(context).hasFailed();
              BindValidationException validation =
                  causeOf(context.getStartupFailure(), BindValidationException.class);
              assertThat(validation.getValidationErrors().getAllErrors())
                  .singleElement()
                  .isInstanceOfSatisfying(
                      FieldError.class,
                      error -> {
                        assertThat(error.getField()).isEqualTo("internalBaseUrl");
                        assertThat(error.getCode()).isEqualTo("Pattern");
                        assertThat(error.getRejectedValue())
                            .isEqualTo("${YRIS_CORE_INTERNAL_BASE_URL}");
                      });
            });
  }

  @Test
  @DisplayName("케이스 67·68 보강 — 실제 qa·prod 값에서 env 가 빈 문자열이면 @NotBlank 로 실패, 주소면 그 값으로 뜬다")
  void cloudProfileWithEnv() throws IOException {
    PropertySource<?> cloud = cloudDocument(documents());

    runner
        .withInitializer(context -> onlyCloudDocument(context.getEnvironment(), cloud))
        .withPropertyValues("YRIS_CORE_INTERNAL_BASE_URL=")
        .run(
            context -> {
              assertThat(context).hasFailed();
              assertThat(
                      causeOf(context.getStartupFailure(), BindValidationException.class)
                          .getValidationErrors()
                          .getAllErrors())
                  .extracting(error -> error.getCode())
                  .contains("NotBlank");
            });
    runner
        .withInitializer(context -> onlyCloudDocument(context.getEnvironment(), cloud))
        .withPropertyValues("YRIS_CORE_INTERNAL_BASE_URL=http://core-api.internal.example:8081")
        .run(
            context ->
                assertThat(context.getBean(CoreInternalProperties.class).internalBaseUrl())
                    .isEqualTo("http://core-api.internal.example:8081"));
  }

  private static final String ON_PROFILE = "spring.config.activate.on-profile";

  private static List<PropertySource<?>> documents() throws IOException {
    return new YamlPropertySourceLoader()
        .load("application", new ClassPathResource("application.yaml"));
  }

  /** {@code application.yaml}의 qa·prod 공용 문서. */
  private static PropertySource<?> cloudDocument(List<PropertySource<?>> documents) {
    return documents.stream()
        .filter(doc -> "qa | prod".equals(String.valueOf(doc.getProperty(ON_PROFILE))))
        .findFirst()
        .orElseThrow();
  }

  /** 그 문서를 맨 앞에 둔다. 실행 기계의 env 는 {@link #runner}가 이미 걷었다. */
  private static void onlyCloudDocument(
      ConfigurableEnvironment environment, PropertySource<?> cloud) {
    environment.getPropertySources().addFirst(cloud);
  }

  private static <T extends Throwable> T causeOf(Throwable failure, Class<T> type) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (type.isInstance(cause)) {
        return type.cast(cause);
      }
    }
    throw new AssertionError("원인 사슬에 " + type.getSimpleName() + " 가 없다: " + failure);
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(CoreInternalProperties.class)
  static class Enabled {}
}
