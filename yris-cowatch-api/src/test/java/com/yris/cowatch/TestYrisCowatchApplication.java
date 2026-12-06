package com.yris.cowatch;

import org.springframework.boot.SpringApplication;

/**
 * 로컬 실행 진입점 — {@code ./gradlew bootTestRun}.
 *
 * <p>Testcontainers가 PostgreSQL·Redis·DynamoDB Local을 띄우므로 이 실행에는 docker-compose가 필요 없다. Docker 데몬은
 * 하드 전제다. 임시 방과 채팅 테스트 클라이언트({@code /stub/chat-test/})는 {@code --spring.profiles.active=stub}으로
 * 띄운다.
 */
public final class TestYrisCowatchApplication {

  private TestYrisCowatchApplication() {}

  public static void main(String[] args) {
    SpringApplication.from(YrisCowatchApplication::main)
        .with(TestcontainersConfiguration.class)
        .run(args);
  }
}
