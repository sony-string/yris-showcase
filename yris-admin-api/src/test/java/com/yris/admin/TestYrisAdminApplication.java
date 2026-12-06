package com.yris.admin;

import org.springframework.boot.SpringApplication;

/**
 * 로컬 실행 진입점 — {@code ./gradlew bootTestRun}.
 *
 * <p>Testcontainers가 PostgreSQL을 띄우므로 docker-compose 파일을 두지 않는다. Docker 데몬은 하드 전제다(testing.md 테스트
 * DB 절의 대가).
 */
public final class TestYrisAdminApplication {

  private TestYrisAdminApplication() {}

  public static void main(String[] args) {
    SpringApplication.from(YrisAdminApplication::main)
        .with(TestcontainersConfiguration.class)
        .run(args);
  }
}
