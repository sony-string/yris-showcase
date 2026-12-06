package com.yris.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.PostgresSpringBootTest;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;

/**
 * 앱 전체가 뜬 직후 크로스 DB 풀 넷이 아직 서지 않았는가 — lazy 풀의 실제 보증이다.
 *
 * <p>단위 테스트({@code CrossDatabaseHibernateSettingsTest})는 Hibernate 설정만 본다. 기동 때 연결을 꺼내는 경로는 그 밖에도
 * 있다 — {@code ddl-auto}가 비면 Boot가 EMF마다 연결을 열어 임베디드 DB인지 보고, 기동 때 크로스 DataSource를 건드리는 빈이 생겨도 같다.
 * 어느 쪽이든 풀이 서는 것은 운영 RDS 연결 한도에서야 드러나므로, 앱 전체 배선 위에서 «풀이 아직 없다»를 본다.
 *
 * <p><strong>새로 뜬 컨텍스트여야 한다.</strong> 캐시된 공용 컨텍스트는 앞선 테스트가 이미 풀을 세웠을 수 있다. 그래서 이 클래스 앞에서 공용 컨텍스트를
 * 버리고 다시 띄운다 — 컨텍스트 수는 늘지 않고, 뒤 테스트는 새로 뜬 것을 이어 쓴다.
 */
@PostgresSpringBootTest
@DirtiesContext(classMode = ClassMode.BEFORE_CLASS)
class CrossDatabaseLazyBootIT {

  @Autowired
  @Qualifier("adminDataSource")
  private HikariDataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private HikariDataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private HikariDataSource guideGenDataSource;

  @Autowired
  @Qualifier("cowatchDataSource")
  private HikariDataSource cowatchDataSource;

  @Autowired
  @Qualifier("chatbotDataSource")
  private HikariDataSource chatbotDataSource;

  @Test
  @DisplayName("기동 직후 크로스 DB 풀 넷은 서지 않았고 자기 DB 풀만 섰다")
  void onlyAdminPoolStartsOnBoot() {
    // 풀 객체는 첫 getConnection에서 생긴다 — 없으면 null이다.
    assertThat(adminDataSource.getHikariPoolMXBean()).as("Flyway가 기동 때 쓴다").isNotNull();
    assertThat(coreDataSource.getHikariPoolMXBean()).as("core").isNull();
    assertThat(guideGenDataSource.getHikariPoolMXBean()).as("guide-gen").isNull();
    assertThat(cowatchDataSource.getHikariPoolMXBean()).as("cowatch").isNull();
    assertThat(chatbotDataSource.getHikariPoolMXBean()).as("chatbot").isNull();
  }
}
