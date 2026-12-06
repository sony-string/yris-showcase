package com.yris.cowatch.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 테스트 소스셋({@code src/test} · {@code src/integrationTest})의 컴파일 산출물.
 *
 * <p>테스트 자신을 검사하는 룰(예: Testcontainers 강제)의 대상이다.
 *
 * <p>산출물 <strong>위치</strong>로 직접 임포트한다. 패키지 이름으로 임포트하면 {@code test} 태스크의 클래스패스만 훑는데 거기엔 {@code
 * integrationTest} 산출물이 없다 — {@code compileIntegrationTestJava}에 의존해 디렉터리를 만들어도 임포트 대상에는 들어오지 않는다.
 * 그 상태에서 전체가 비었는지만 보면 {@code test} 산출물 덕에 통과하므로, 통합 소스셋이 룰 검사 밖에 있다는 사실이 드러나지 않는다. 그래서 두 디렉터리를 각각
 * 짚고 각각 최소 1건을 단언한다.
 */
final class TestClasses {

  private static final String TEST_OUTPUT_DIR = "test";
  private static final String INTEGRATION_TEST_OUTPUT_DIR = "integrationTest";

  private TestClasses() {}

  static JavaClasses importAll() {
    Path testOutput = outputDirOf(TestClasses.class);
    Path integrationTestOutput = testOutput.resolveSibling(INTEGRATION_TEST_OUTPUT_DIR);

    requireDirectory(testOutput);
    requireDirectory(integrationTestOutput);

    JavaClasses imported = new ClassFileImporter().importPaths(testOutput, integrationTestOutput);

    for (Path output : List.of(testOutput, integrationTestOutput)) {
      requireImported(imported, output);
    }
    return imported;
  }

  private static Path outputDirOf(Class<?> anchor) {
    URI location =
        URI.create(anchor.getProtectionDomain().getCodeSource().getLocation().toString());
    return Path.of(location);
  }

  private static void requireDirectory(Path output) {
    if (!Files.isDirectory(output)) {
      throw new IllegalStateException(
          ("%s 가 없다 — 이 룰이 그 소스셋을 검사하지 않는다. " + "test 태스크의 compileIntegrationTestJava 의존을 확인하라.")
              .formatted(output));
    }
  }

  private static void requireImported(JavaClasses imported, Path output) {
    boolean present =
        imported.stream()
            .anyMatch(
                clazz ->
                    clazz
                        .getSource()
                        .map(source -> source.getUri().toString().contains(output.toString()))
                        .orElse(false));
    if (!present) {
      throw new IllegalStateException(
          "%s 에서 클래스를 하나도 임포트하지 못했다 — 이 룰이 그 소스셋을 빈 집합으로 검사하고 있다.".formatted(output));
    }
  }
}
