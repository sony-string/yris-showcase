package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 서버는 이미지를 받거나 자르지 않는다(ARCH LD-11, SPEC-FDH-230-api 케이스 183).
 *
 * <p>기본 포스터와 TMDB 배경 고르기(가이드 커버의 TMDB 포스터 고르기도 같다 — SPEC-FDH-135-cover)는 어드민 화면이 TMDB 이미지 CDN에서 원본을
 * 받아 자르고 올린다. 서버는 목록의 주소만 만든다 — 그래서 CDN 주소는 그 한 곳({@code common/image/TmdbImages})에만 있고, JDK 이미지
 * 입출력은 프로덕션 코드에 들어오지 않는다.
 *
 * <p>주소는 소스 스캔으로 본다 — 막을 대상이 타입이 아니라 문자열이다(케이스 159와 같은 이유). 이미지 처리는 ArchUnit 의존 룰로 본다 — {@code
 * import}가 아니라 완전한 이름으로 써도 걸린다.
 */
class CowatchImageBoundaryTest {

  private static final List<Path> MAIN_ROOTS =
      List.of(Path.of("src", "main", "java"), Path.of("src", "main", "resources"));

  private static final Pattern TMDB_IMAGE_HOST = Pattern.compile("image\\.tmdb\\.org");

  private static final Pattern IMAGE_IMPORT =
      Pattern.compile(
          "^\\s*import\\s+(?:static\\s+)?(?:javax\\.imageio|java\\.awt)\\.", Pattern.MULTILINE);

  @Test
  @DisplayName("케이스 183 — src/main에서 image.tmdb.org 문자열은 TMDB 이미지 주소 만들기 한 곳(TmdbImages)뿐이다")
  void tmdbImageHostOnlyInBackdropUrls() {
    Map<Path, Long> mentions =
        mainFiles().stream()
            .collect(Collectors.toMap(Function.identity(), CowatchImageBoundaryTest::hostCount))
            .entrySet()
            .stream()
            .filter(entry -> entry.getValue() > 0)
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

    assertThat(mentions).as("TMDB 이미지 CDN 주소를 담은 프로덕션 파일과 그 횟수").hasSize(1);
    Map.Entry<Path, Long> only = mentions.entrySet().iterator().next();
    assertThat(only.getKey().getFileName().toString()).isEqualTo("TmdbImages.java");
    assertThat(only.getValue()).isEqualTo(1L);
  }

  @Test
  @DisplayName("케이스 183 — src/main 자바에 javax.imageio·java.awt import가 0건이다")
  void noImageImports() {
    List<Path> javaFiles =
        mainFiles().stream().filter(path -> path.toString().endsWith(".java")).toList();

    assertThat(javaFiles).as("검사 대상이 0건이면 이 테스트는 아무것도 보증하지 않는다").isNotEmpty();
    assertThat(javaFiles.stream().filter(CowatchImageBoundaryTest::importsImageIo))
        .as("이미지 입출력을 가져오는 프로덕션 파일")
        .isEmpty();
  }

  @Test
  @DisplayName("케이스 183 — 프로덕션 클래스가 javax.imageio·java.awt에 의존하지 않는다")
  void noImageDependencies() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("javax.imageio..", "java.awt..")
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

  private static long hostCount(Path path) {
    Matcher matcher = TMDB_IMAGE_HOST.matcher(read(path));
    long count = 0;
    while (matcher.find()) {
      count++;
    }
    return count;
  }

  private static boolean importsImageIo(Path path) {
    return IMAGE_IMPORT.matcher(read(path)).find();
  }

  /** 바이트로 읽어 문자 집합이 다른 파일에서도 멈추지 않는다. */
  private static String read(Path path) {
    try {
      return new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1);
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(path), e);
    }
  }
}
