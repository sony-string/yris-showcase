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
 * {@code yris_core}의 JPA 층 — 작품 축을 직접 읽고 쓴다({@code cross-database.md} §5-1).
 *
 * <p><strong>이 스토리가 그 승격을 진다.</strong> 규범이 <em>"첫 core 엔티티를 만드는 스토리가 EntityManagerFactory와 함께
 * JpaTransactionManager로 승격시킨다"</em>로 몫을 지정했고, 작품 등록(FDH-135)이 {@code anime}·{@code translation}을
 * JPA로 다루는 첫 스토리다. 승격 전에는 {@code coreTransactionManager}가 {@code JdbcTransactionManager}였다.
 *
 * <p>스키마 소유자는 {@code yris-core-api}다. 어드민은 읽고 쓸 뿐 마이그레이션을 걸지 않으므로 Flyway도 {@code ddl-auto}도 이 DB에
 * 닿지 않는다(D-37 5항).
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
    basePackages = "com.yris.admin.crossdb.core.repository",
    entityManagerFactoryRef = "coreEntityManagerFactory",
    transactionManagerRef = "coreTransactionManager")
public class CoreJpaConfig {

  /** 남의 DB 엔티티는 도메인 축이 아니라 형제 축 {@code crossdb} 아래에 산다(§5-2-3). */
  public static final String[] ENTITY_PACKAGES = {"com.yris.admin.crossdb.core.entity"};

  @Bean
  public LocalContainerEntityManagerFactoryBean coreEntityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("coreDataSource") DataSource dataSource) {
    return builder
        .dataSource(dataSource)
        .packages(ENTITY_PACKAGES)
        .properties(CrossDatabaseHibernateSettings.NO_CONNECTION_ON_BOOT)
        .build();
  }

  /**
   * 쓸 때 이름을 반드시 명시한다: {@code @Transactional("coreTransactionManager")}.
   *
   * <p>생략하면 primary({@code yris_admin})에 붙어 core 쓰기가 엉뚱한 트랜잭션에 묶인다 — 예외도 나지 않고 롤백 경계만 조용히
   * 틀어진다(§4-1).
   */
  @Bean
  public JpaTransactionManager coreTransactionManager(
      @Qualifier("coreEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaTransactionManager(entityManagerFactory);
  }
}
