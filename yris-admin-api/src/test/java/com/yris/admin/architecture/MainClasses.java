package com.yris.admin.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.yris.admin.YrisAdminApplication;
import java.net.URL;
import java.util.List;
import java.util.Optional;

/**
 * 구조 룰의 검사 대상 = {@code src/main}의 프로덕션 클래스뿐이다.
 *
 * <p>패키지 이름으로 임포트하면 test·testFixtures 산출물이 같은 베이스 패키지에 있어 함께 딸려온다 — 테스트 지원 클래스가 도메인 패키지로 오인된다. 그래서
 * main 산출물의 위치(디렉터리든 jar든)를 런타임에 되짚어 그 위치만 임포트한다.
 *
 * <p>임포트 결과가 비면 룰 전체가 {@code allowEmptyShould(true)} 아래에서 조용히 통과한다 — 이 슬라이스가 없애려는 실패 모드 그 자체다. 그래서
 * 애플리케이션 클래스를 센티널로 두고 없으면 시끄럽게 터뜨린다.
 */
final class MainClasses {

  static final String BASE_PACKAGE = "com.yris.admin";

  /**
   * 도메인이 아닌 최상위 하위 패키지.
   *
   * <p>common은 공용 레이어, architecture는 이 룰셋 자신이다. <strong>crossdb는 도메인이 아니라 형제 축</strong>이다({@code
   * cross-database.md} §5-2-3) — 남의 논리 DB 엔티티를 도메인 축에서 떼어 놓기 위한 자리이고, 그 안의 {@code core}·{@code
   * guidegen}은 도메인 이름이 아니라 <em>논리 DB 이름</em>이다. 여기 넣지 않으면 룰 5가 {@code anime/service → crossdb/*}
   * 참조를 «도메인 크로스 참조»로 오판해 정상 배선을 막는다.
   */
  private static final List<String> NON_DOMAIN_SEGMENTS =
      List.of("common", "architecture", "crossdb");

  private MainClasses() {}

  static JavaClasses importAll() {
    URL mainOutput = YrisAdminApplication.class.getProtectionDomain().getCodeSource().getLocation();
    JavaClasses imported = new ClassFileImporter().importUrl(mainOutput);

    boolean sentinelPresent =
        imported.stream()
            .anyMatch(clazz -> clazz.getName().equals(YrisAdminApplication.class.getName()));
    if (!sentinelPresent) {
      throw new IllegalStateException(
          "main 산출물(%s)에서 %s를 찾지 못했다 — 구조 룰이 빈 집합을 검사하고 있다."
              .formatted(mainOutput, YrisAdminApplication.class.getName()));
    }
    return imported;
  }

  /** 클래스가 속한 도메인 패키지명. 도메인 밖(루트 직속·common·architecture)이면 비어 있다. */
  static Optional<String> domainOf(JavaClass clazz) {
    return domainOf(clazz.getPackageName());
  }

  static Optional<String> domainOf(String packageName) {
    if (!packageName.startsWith(BASE_PACKAGE + ".")) {
      return Optional.empty();
    }
    String first = packageName.substring(BASE_PACKAGE.length() + 1).split("\\.")[0];
    return NON_DOMAIN_SEGMENTS.contains(first) ? Optional.empty() : Optional.of(first);
  }

  static boolean hasSegment(JavaClass clazz, String segment) {
    return List.of(clazz.getPackageName().split("\\.")).contains(segment);
  }

  static boolean hasInterdomainDto(JavaClass clazz) {
    return clazz.getPackageName().contains(".dto.interdomain");
  }
}
