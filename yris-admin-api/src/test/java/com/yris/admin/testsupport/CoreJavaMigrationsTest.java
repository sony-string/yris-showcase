package com.yris.admin.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * core Java 마이그레이션 가드(SPEC-FDH-294-admin-be §6, 케이스 66) — 결과를 옮기지 않은 Java 마이그레이션이 생기면 적재를 멈춘다.
 *
 * <p>가드가 조용히 지나가면 테스트 스키마가 운영과 다른 채 초록이 된다. 판정만 따로 떼어 컨테이너 없이 본다.
 */
class CoreJavaMigrationsTest {

  @Test
  @DisplayName("케이스 66 — V19·V21 밖 파일(V30__x.java)이 있으면 그 이름을 담아 실패한다")
  void stopsOnUnknownJavaMigration() {
    assertThatThrownBy(
            () ->
                CoreJavaMigrations.requireKnown(
                    List.of(
                        "V19__nickname_not_null.java",
                        "V21__nickname_code_numeric.java",
                        "V30__x.java")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("V30__x.java")
        .hasMessageContaining(CoreJavaMigrations.RESULTS_RESOURCE);
  }

  @Test
  @DisplayName("아는 두 파일이면 통과하고, 하나가 사라져도 실패한다")
  void acceptsExactlyTheKnownFiles() {
    assertThatCode(
            () ->
                CoreJavaMigrations.requireKnown(
                    List.of("V21__nickname_code_numeric.java", "V19__nickname_not_null.java")))
        .doesNotThrowAnyException();
    assertThatThrownBy(
            () -> CoreJavaMigrations.requireKnown(List.of("V19__nickname_not_null.java")))
        .hasMessageContaining("V21__nickname_code_numeric.java");
  }

  @Test
  @DisplayName("형제 레포의 지금 목록이 아는 두 파일과 같다")
  void siblingRepoHasOnlyKnownFiles() {
    List<String> files =
        CoreJavaMigrations.listFiles(SiblingRepos.directory(CoreJavaMigrations.DIRECTORY));

    assertThat(files).containsExactlyInAnyOrderElementsOf(CoreJavaMigrations.KNOWN);
  }

  @Test
  @DisplayName("스키마 결과 SQL 이 testFixtures 리소스로 읽힌다")
  void loadsResultsSql() {
    assertThat(CoreJavaMigrations.resultsSql())
        .contains("nickname_code TYPE BIGINT")
        .contains("nickname SET NOT NULL");
  }
}
