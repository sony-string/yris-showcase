package com.yris.admin.common.config;

import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

/**
 * 자기 DB({@code yris_admin})의 JPA 층.
 *
 * <p><strong>여기가 생긴 이유는 남의 DB 때문이다.</strong> {@code EntityManagerFactory}를 하나라도 직접 등록하는 순간 Boot의
 * JPA 오토컨피그가 물러난다({@code @ConditionalOnMissingBean({LocalContainerEntityManagerFactoryBean,
 * EntityManagerFactory})}) — {@code DataSourceConfig}가 겪은 것과 <strong>같은 함정이 EMF 층에서 재현된다</strong>.
 * 그래서 크로스 DB EMF를 세우는 스토리가 자기 DB 몫도 함께 떠안는다({@code cross-database.md} §5-2-1).
 *
 * <p><strong>{@code packages}를 {@code com.yris.admin}으로 주지 않는다.</strong> {@code packagesToScan}은
 * 접두어 매칭이라 그렇게 주면 {@code crossdb} 아래 남의 DB 엔티티까지 이 EMF에 딸려 들어간다 — 앱은 뜨고 첫 조회에서 "테이블 없음"으로
 * 터진다(§5-2-2). 세 목록이 서로를 포함하지 않는 형제여야 갈리므로 도메인 패키지를 나열한다.
 *
 * <p><strong>나열은 빠뜨려도 조용하다.</strong> 새 도메인의 {@code entity}·{@code repository}를 여기 더하지 않으면 그 도메인만 매핑
 * 없이 부팅에 성공한다. 그래서 {@link #ENTITY_PACKAGES}를 상수로 노출하고 {@code EntityPackageTest}가 이 목록 자체를 검사 대상으로
 * 삼는다 — 룰과 배선이 같은 문자열을 본다.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
    basePackages = {
      "com.yris.admin.audit.repository",
      "com.yris.admin.auth.repository",
      "com.yris.admin.cowatchschedule.repository",
      "com.yris.admin.policy.repository"
    },
    entityManagerFactoryRef = "entityManagerFactory",
    transactionManagerRef = "transactionManager")
public class AdminJpaConfig {

  /** 자기 DB 엔티티가 사는 곳. 도메인이 늘면 여기 한 줄이 는다(그리고 위 {@code basePackages}에도). */
  public static final String[] ENTITY_PACKAGES = {
    "com.yris.admin.audit.entity",
    "com.yris.admin.auth.entity",
    "com.yris.admin.cowatchschedule.entity",
    "com.yris.admin.policy.entity"
  };

  /**
   * 이름이 {@code entityManagerFactory}인 것은 규약이다 — 오토컨피그가 쓰던 이름을 그대로 이어받아
   * {@code @EnableJpaRepositories} 기본 참조와 슬라이스 테스트가 종전대로 붙는다.
   */
  @Bean
  @Primary
  public LocalContainerEntityManagerFactoryBean entityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("adminDataSource") DataSource dataSource) {
    return builder.dataSource(dataSource).packages(ENTITY_PACKAGES).build();
  }

  /**
   * 자기 DB의 트랜잭션 매니저.
   *
   * <p>{@code DataSourceConfig}에 있던 것을 EMF 옆으로 옮겼다 — 이 빈은 DataSource가 아니라 <strong>EMF에
   * 묶인다</strong>. 이름({@code transactionManager})은 그대로다: 자기 DB 쓰기도
   * {@code @Transactional("transactionManager")}처럼 이름을 명시하며 그 이름이 여기를 가리킨다({@code
   * TransactionManagerNamingTest}가 생략을 막는다).
   */
  @Bean
  @Primary
  public JpaTransactionManager transactionManager(
      @Qualifier("entityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaTransactionManager(entityManagerFactory);
  }
}
