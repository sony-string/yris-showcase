package com.yris.cowatch.schedule;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 공유 컨테이너 안에 새 DB를 만들어 Flyway를 직접 돌린다 — 자동 커밋 쓰기·여러 연결·역할 권한을 공유 {@code yris_cowatch}에 남기지 않고 보려는
 * 것이다.
 *
 * <p>{@code RoomSystemMigrationTest}와 같은 방식이다. {@code CREATE DATABASE}는 트랜잭션 안에서 돌지 않으므로 쓰는 테스트는
 * 테스트 트랜잭션을 끈다. 끝에 {@link #drop()}으로 지운다.
 */
final class FreshDatabase {

  private final String name;
  private final String sharedUrl;
  private final DataSource shared;

  /**
   * @param name 새 DB 이름
   * @param sharedUrl 공유 컨테이너 접속 주소 — DB 이름만 바꿔 쓴다
   * @param shared 컨텍스트가 쓰는 {@code yris_cowatch}에 superuser로 붙는 데이터 소스
   */
  FreshDatabase(String name, String sharedUrl, DataSource shared) {
    this.name = name;
    this.sharedUrl = sharedUrl;
    this.shared = shared;
  }

  void create() {
    superuser().sql("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)").update();
    superuser().sql("CREATE DATABASE " + name).update();
  }

  MigrateResult migrate(String user, String password) {
    return Flyway.configure().dataSource(url(), user, password).load().migrate();
  }

  void drop() {
    superuser().sql("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)").update();
  }

  /** 문장마다 새 연결을 여는 자동 커밋 데이터 소스. */
  DataSource dataSource(String user, String password) {
    return new DriverManagerDataSource(url(), user, password);
  }

  /** 컨텍스트가 쓰는 {@code yris_cowatch}에 superuser로, 자동 커밋으로 붙는다. */
  JdbcClient superuser() {
    return JdbcClient.create(shared);
  }

  /** 공유 컨테이너 접속 주소에서 DB 이름만 바꾼다. 뒤에 붙은 접속 인자는 그대로 둔다. */
  private String url() {
    int query = sharedUrl.indexOf('?');
    String base = query < 0 ? sharedUrl : sharedUrl.substring(0, query);
    String parameters = query < 0 ? "" : sharedUrl.substring(query);
    return base.substring(0, base.lastIndexOf('/') + 1) + name + parameters;
  }
}
