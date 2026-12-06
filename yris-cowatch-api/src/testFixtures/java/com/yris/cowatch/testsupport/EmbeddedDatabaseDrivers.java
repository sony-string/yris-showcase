package com.yris.cowatch.testsupport;

import java.util.List;

/**
 * 임베디드 DB 드라이버가 클래스패스에 올라왔는지 확인하는 수단.
 *
 * <p>{@code build.gradle}의 exclude는 주석뿐이라 지워져도 조용히 원상복구된다. 그때 {@code
 * TestcontainersEnforcementTest}는 여전히 초록이다 — H2가 있으면 {@code @Import}를 빠뜨려도 부팅이 성공하므로 그 룰이 잡는 것은 룰
 * 위반이지 실제 엔진이 아니다. 그래서 클래스패스 자체를 단언한다.
 *
 * <p>테스트 프레임워크에 의존하지 않는다 — 두 테스트 소스셋이 각자의 단언 도구로 이 결과를 검사한다.
 */
public final class EmbeddedDatabaseDrivers {

  /** exclude 대상과 1:1로 맞춘다({@code build.gradle}의 {@code configurations.configureEach}). */
  private static final List<String> DRIVER_CLASSES =
      List.of(
          "org.h2.Driver",
          "org.hsqldb.jdbc.JDBCDriver",
          "org.apache.derby.jdbc.EmbeddedDriver",
          "org.apache.derby.iapi.jdbc.AutoloadedDriver");

  private EmbeddedDatabaseDrivers() {}

  /** 클래스패스에서 실제로 로드되는 임베디드 드라이버 목록. 비어 있어야 한다. */
  public static List<String> presentOnClasspath() {
    return DRIVER_CLASSES.stream().filter(EmbeddedDatabaseDrivers::isLoadable).toList();
  }

  private static boolean isLoadable(String className) {
    try {
      Class.forName(className, false, EmbeddedDatabaseDrivers.class.getClassLoader());
      return true;
    } catch (ClassNotFoundException | LinkageError absent) {
      return false;
    }
  }
}
