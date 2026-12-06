package com.yris.admin.common.config;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

/**
 * {@code yris_cowatch}의 JPA 층 — 같이보기 작품·회차 표 셋(FDH-230, SD-15)과 채팅 Slack 알림 스위치 표(FDH-300)를 쓰고,
 * 편성표({@code schedule_slot} — 편성 실행·편성표 조회)를 읽고 운영 편성을 넣고 취소한다({@code cancelled_at}).
 *
 * <p>스키마 소유자는 {@code yris-cowatch-api}다. 어드민은 표를 읽고 쓸 뿐 마이그레이션을 걸지 않는다 — Flyway도 {@code ddl-auto}도
 * 이 DB에 닿지 않는다(D-37 5항). 테스트 표는 형제 레포 마이그레이션 원본을 적재해 만든다.
 *
 * <p>다른 크로스 DB 설정과 같은 함정을 진다: EMF를 직접 등록하면 JPA 오토컨피그가 물러나므로 자기 DB 몫은 {@code AdminJpaConfig}가 세운다.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
    basePackages = "com.yris.admin.crossdb.cowatch.repository",
    entityManagerFactoryRef = "cowatchEntityManagerFactory",
    transactionManagerRef = "cowatchTransactionManager")
public class CowatchJpaConfig {

  public static final String[] ENTITY_PACKAGES = {"com.yris.admin.crossdb.cowatch.entity"};

  @Bean
  public LocalContainerEntityManagerFactoryBean cowatchEntityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("cowatchDataSource") DataSource dataSource) {
    return builder
        .dataSource(dataSource)
        .packages(ENTITY_PACKAGES)
        .properties(CrossDatabaseHibernateSettings.NO_CONNECTION_ON_BOOT)
        .build();
  }

  /**
   * 쓸 때 이름을 반드시 명시한다: {@code @Transactional(transactionManager = "cowatchTransactionManager")}.
   *
   * <p>생략하면 primary({@code yris_admin})에 붙어 같이보기 쓰기가 엉뚱한 트랜잭션에 묶인다 — 작품 행 잠금(LD-2)도 조용히 사라진다.
   */
  @Bean
  public JpaTransactionManager cowatchTransactionManager(
      @Qualifier("cowatchEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaTransactionManager(entityManagerFactory);
  }
}
