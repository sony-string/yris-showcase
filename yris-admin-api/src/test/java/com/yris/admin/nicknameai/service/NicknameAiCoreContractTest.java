package com.yris.admin.nicknameai.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.SiblingRepos;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * 판정 설정 두 벌의 대조(ARCH-FDH-327 §7) — 어드민이 쓰는 해시 이름·화면이 말하는 기본값이 core-api 원본과 같은 글자인가.
 *
 * <p>설정 해시는 admin-api 가 쓰고 core-api 가 읽는다. 키·칸 이름이 한 글자라도 갈리면 저장은 «성공»하는데 판정은 기본값으로 돈다. 기본값이 갈리면
 * 화면이 기본값이라 말하는 칸을 판정은 다른 값으로 막는다. 그래서 형제 레포의 원문을 직접 읽어 견준다 — 원본이 바뀌면 이 테스트가 먼저 빨개진다. 형제 레포가
 * 없으면 스키마 적재와 같은 문구로 실패한다({@link SiblingRepos}).
 */
class NicknameAiCoreContractTest {

  private static final String CORE_APPLICATION_YAML =
      "yris-core-api/src/main/resources/application.yaml";

  private static final String CORE_USERS_SERVICE =
      "yris-core-api/src/main/java/com/yris/core/users/service";

  private static final String CORE_THRESHOLDS_SOURCE =
      CORE_USERS_SERVICE + "/NicknameAiThresholds.java";

  /** 이 레포의 설정 원본 — 테스트 작업 디렉터리(프로젝트 루트) 기준. */
  private static final Path ADMIN_APPLICATION_YAML = Path.of("src/main/resources/application.yaml");

  @Test
  @DisplayName("케이스 26 — 기본값 세 쌍이 두 application.yaml 첫 문서에서 같다(기준값은 수로 비교)")
  void defaultsMatchCoreApplicationYaml() throws IOException {
    PropertySource<?> admin = firstDocument(ADMIN_APPLICATION_YAML);
    PropertySource<?> core = firstDocument(SiblingRepos.file(CORE_APPLICATION_YAML));

    assertThat(
            decimal(admin, "yris.admin.nickname-ai.default-threshold")
                .compareTo(decimal(core, "yris.users.nickname-ai.threshold")))
        .as("admin default-threshold ↔ core threshold")
        .isZero();
    assertThat(integer(admin, "yris.admin.nickname-ai.attempt-limit.default-max-rejections"))
        .as("admin default-max-rejections ↔ core max-rejections")
        .isEqualTo(integer(core, "yris.users.nickname-ai.attempt-limit.max-rejections"));
    assertThat(integer(admin, "yris.admin.nickname-ai.attempt-limit.default-window-minutes"))
        .as("admin default-window-minutes ↔ core window-minutes")
        .isEqualTo(integer(core, "yris.users.nickname-ai.attempt-limit.window-minutes"));
  }

  @Test
  @DisplayName("케이스 25 — core NicknameAiThresholds 원문에 기준값 해시 키·질문 칸 리터럴이 admin 상수와 같은 글자로 있다")
  void thresholdHashNamesMatchCoreSource() {
    String source = read(SiblingRepos.file(CORE_THRESHOLDS_SOURCE));

    assertThat(source)
        .contains(
            literal(NicknameAiThresholdStore.KEY),
            literal(NicknameAiThresholdStore.FIELD_INAPPROPRIATE),
            literal(NicknameAiThresholdStore.FIELD_POLITICAL),
            literal(NicknameAiThresholdStore.FIELD_IMPERSONATION));
    assertThat(NicknameAiThresholdStore.KEY).isEqualTo("config:nickname-ai:thresholds");
  }

  @Test
  @DisplayName("케이스 25 — core users/service 에서 시도 한도 해시 키 리터럴을 가진 파일은 하나이고, 그 파일에 두 칸 리터럴이 있다")
  void attemptLimitHashNamesMatchCoreSource() throws IOException {
    Path directory = SiblingRepos.directory(CORE_USERS_SERVICE);
    List<Path> owners;
    try (Stream<Path> files = Files.list(directory)) {
      owners =
          files
              .filter(path -> path.getFileName().toString().endsWith(".java"))
              .filter(path -> read(path).contains(literal(NicknameAiAttemptLimitStore.KEY)))
              .toList();
    }

    assertThat(owners)
        .as("키 리터럴 %s 은 core 한 파일에만 있어야 한다", NicknameAiAttemptLimitStore.KEY)
        .hasSize(1);
    assertThat(read(owners.getFirst()))
        .contains(
            literal(NicknameAiAttemptLimitStore.FIELD_MAX_REJECTIONS),
            literal(NicknameAiAttemptLimitStore.FIELD_WINDOW_MINUTES));
    assertThat(NicknameAiAttemptLimitStore.KEY).isEqualTo("config:nickname-ai:attempt-limit");
  }

  /** yaml 의 첫 문서 — 프로필 문서(`---` 뒤)는 보지 않는다. 기본값은 첫 문서에 있다. */
  private static PropertySource<?> firstDocument(Path yaml) throws IOException {
    List<PropertySource<?>> documents =
        new YamlPropertySourceLoader()
            .load(yaml.toString(), new FileSystemResource(yaml.toAbsolutePath()));
    assertThat(documents).as("%s 에 문서가 없다", yaml).isNotEmpty();
    return documents.getFirst();
  }

  private static BigDecimal decimal(PropertySource<?> source, String name) {
    return new BigDecimal(value(source, name));
  }

  private static int integer(PropertySource<?> source, String name) {
    return Integer.parseInt(value(source, name));
  }

  private static String value(PropertySource<?> source, String name) {
    Object value = source.getProperty(name);
    assertThat(value).as("%s 에 %s 가 없다", source.getName(), name).isNotNull();
    return value.toString();
  }

  private static String literal(String text) {
    return "\"" + text + "\"";
  }

  private static String read(Path path) {
    try {
      return Files.readString(path, StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new IllegalStateException("%s 를 읽지 못했다".formatted(path), exception);
    }
  }
}
