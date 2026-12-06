package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 서버는 넷플릭스를 부르지 않는다(SD-28, NFR-1, SPEC-FDH-230-api 케이스 159).
 *
 * <p>넷플릭스는 관리자 크롬의 어드민 확장이 읽고, 서버는 화면이 올린 결과만 검사한다. 서버 호출이 되살아나지 않도록 넷플릭스 주소 문자열이
 * 프로덕션 소스·설정에 다시 들어오는 것을 막는다.
 *
 * <p>ArchUnit이 아니라 소스 스캔인 이유: 막을 대상이 타입이 아니라 주소 문자열이다. 설정 파일에 사는 주소는 바이트코드 의존 그래프에 잡히지 않는다.
 *
 * <p>수집은 관리자가 시작할 때만 한다(SD-3) — 스케줄러가 끼지 못하게 하는 룰도 여기 둔다.
 */
class CowatchNetflixBoundaryTest {

  private static final List<Path> MAIN_ROOTS =
      List.of(Path.of("src", "main", "java"), Path.of("src", "main", "resources"));

  private static final String NETFLIX_HOST = "netflix.com";

  /** 서버는 TVING도 부르지 않는다(SD-10, NFR-1) — 주소 상수는 어드민 확장에만 있다. */
  private static final String TVING_HOST = "tving.com";

  /** 서버는 쿠팡플레이도 부르지 않는다(cowatch-extension#66) — 주소 상수는 어드민 확장에만 있다. */
  private static final String COUPANG_PLAY_HOST = "coupangplay.com";

  @Test
  @DisplayName("케이스 159 — src/main 자바·리소스에 netflix.com 문자열이 0건이다")
  void noNetflixHostInMainSources() {
    List<Path> files = mainFiles();

    assertThat(files)
        .as("검사 대상이 0건이면 이 테스트는 아무것도 보증하지 않는다")
        .anyMatch(path -> path.toString().endsWith(".java"))
        .anyMatch(path -> path.toString().endsWith("application.yaml"));
    assertThat(files.stream().filter(path -> mentions(path, NETFLIX_HOST)))
        .as("넷플릭스 주소를 담은 프로덕션 파일")
        .isEmpty();
  }

  @Test
  @DisplayName("SPEC-FDH-409-admin A2 — src/main 자바·리소스에 tving.com 문자열이 0건이다")
  void noTvingHostInMainSources() {
    List<Path> files = mainFiles();

    assertThat(files)
        .as("검사 대상이 0건이면 이 테스트는 아무것도 보증하지 않는다")
        .anyMatch(path -> path.toString().endsWith(".java"))
        .anyMatch(path -> path.toString().endsWith("application.yaml"));
    assertThat(files.stream().filter(path -> mentions(path, TVING_HOST)))
        .as("TVING 주소를 담은 프로덕션 파일")
        .isEmpty();
  }

  @Test
  @DisplayName("cowatch-extension#66 — src/main 자바·리소스에 coupangplay.com 문자열이 0건이다")
  void noCoupangPlayHostInMainSources() {
    List<Path> files = mainFiles();

    assertThat(files)
        .as("검사 대상이 0건이면 이 테스트는 아무것도 보증하지 않는다")
        .anyMatch(path -> path.toString().endsWith(".java"))
        .anyMatch(path -> path.toString().endsWith("application.yaml"));
    assertThat(files.stream().filter(path -> mentions(path, COUPANG_PLAY_HOST)))
        .as("쿠팡플레이 주소를 담은 프로덕션 파일")
        .isEmpty();
  }

  @Test
  @DisplayName("케이스 159 — cowatch 패키지에 @Scheduled가 없다")
  void noSchedulerInCowatch() {
    noMethods()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage("..cowatch..")
        .should()
        .beAnnotatedWith(Scheduled.class)
        .allowEmptyShould(true)
        .check(MainClasses.importAll());
  }

  private static List<Path> mainFiles() {
    return MAIN_ROOTS.stream()
        .flatMap(
            root -> {
              try (Stream<Path> paths = Files.walk(root)) {
                return paths.filter(Files::isRegularFile).toList().stream();
              } catch (IOException e) {
                throw new UncheckedIOException("%s 를 읽지 못했다".formatted(root.toAbsolutePath()), e);
              }
            })
        .toList();
  }

  /** 대소문자를 가리지 않는다. 바이트로 읽어 문자 집합이 다른 파일에서도 멈추지 않는다. */
  private static boolean mentions(Path path, String host) {
    try {
      return new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1)
          .toLowerCase(Locale.ROOT)
          .contains(host);
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(path), e);
    }
  }
}
