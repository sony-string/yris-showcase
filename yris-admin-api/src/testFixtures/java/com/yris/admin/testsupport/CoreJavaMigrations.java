package com.yris.admin.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * core-api 의 <strong>Java 마이그레이션</strong>을 테스트 스키마에 맞추는 수단(SPEC-FDH-294-admin-be §6 · ARCH-FDH-294
 * §7).
 *
 * <p>테스트 적재는 core 원본 {@code .sql}만 실행한다. Java 마이그레이션(V19·V21)은 Flyway 없이는 돌릴 수 없어 빠지고, 그러면 {@code
 * user_profiles.nickname_code}가 운영 {@code BIGINT}가 아니라 {@code VARCHAR(6)}로, {@code nickname}이 NULL
 * 허용으로 남는다. 회원 관리가 그 칸에 쓰므로 두 마이그레이션의 <strong>스키마 결과</strong>를 {@value #RESULTS_RESOURCE}로 21번 자리에서
 * 실행한다.
 *
 * <p>Java 마이그레이션이 늘면 그 결과는 이 파일에 없다 — 그래서 목록이 아는 두 파일과 다르면 적재를 멈춘다. 조용히 지나가면 테스트 스키마가 운영과 다른 채 초록이
 * 된다.
 */
public final class CoreJavaMigrations {

  /** core-api Java 마이그레이션 폴더 — 형제 레포 기준. */
  public static final String DIRECTORY = "yris-core-api/src/main/java/db/migration";

  /** 스키마 결과를 이미 옮긴 파일들. */
  public static final Set<String> KNOWN =
      Set.of("V19__nickname_not_null.java", "V21__nickname_code_numeric.java");

  /** 그 결과를 실행할 자리 — 이 번호의 원본 {@code .sql}이 없고, 이보다 큰 번호보다 먼저 돈다. */
  public static final long RESULTS_VERSION = 21;

  /** 두 마이그레이션의 스키마 결과 — testFixtures 리소스. */
  public static final String RESULTS_RESOURCE = "core-java-migration-results.sql";

  private CoreJavaMigrations() {}

  /** 형제 레포 폴더의 {@code .java} 파일 이름 — 이름순. */
  public static List<String> listFiles(Path directory) {
    try (Stream<Path> files = Files.list(directory)) {
      return files
          .map(path -> path.getFileName().toString())
          .filter(name -> name.endsWith(".java"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(directory), e);
    }
  }

  /**
   * 목록이 아는 두 파일과 같은지 본다 — 다르면 새 파일·빠진 파일 이름을 담아 실패한다.
   *
   * @throws IllegalStateException 목록이 {@link #KNOWN}과 다를 때
   */
  public static void requireKnown(List<String> fileNames) {
    Set<String> added = new TreeSet<>(fileNames);
    added.removeAll(KNOWN);
    Set<String> removed = new TreeSet<>(KNOWN);
    fileNames.forEach(removed::remove);
    if (added.isEmpty() && removed.isEmpty()) {
      return;
    }
    List<String> problems = new ArrayList<>();
    if (!added.isEmpty()) {
      problems.add("새 core Java 마이그레이션 %s — 그 스키마 결과를 %s 에 더하라".formatted(added, RESULTS_RESOURCE));
    }
    if (!removed.isEmpty()) {
      problems.add(
          "사라진 core Java 마이그레이션 %s — %s 와 CoreJavaMigrations.KNOWN 을 다시 맞춰라"
              .formatted(removed, RESULTS_RESOURCE));
    }
    throw new IllegalStateException("core 테스트 스키마 적재를 멈춘다. " + String.join(" / ", problems));
  }

  /** 스키마 결과 SQL 원문. */
  public static String resultsSql() {
    try (InputStream in =
        CoreJavaMigrations.class.getClassLoader().getResourceAsStream(RESULTS_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException("testFixtures 리소스 %s 가 없다".formatted(RESULTS_RESOURCE));
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다".formatted(RESULTS_RESOURCE), e);
    }
  }
}
