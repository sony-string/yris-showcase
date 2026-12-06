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
 * {@code yris_guide_gen}의 JPA 층 — <strong>{@code contract} 스키마의 뷰만</strong> 매핑한다({@code
 * cross-database.md} §5-2).
 *
 * <p>파이프라인 저장소에 닿는 수단은 둘로 갈린다. <strong>읽기(뷰)는 여기 EMF를 탄 읽기 전용 엔티티</strong>이고, <strong>쓰기(함수 호출)는
 * {@code guideGenJdbcClient}</strong>다 — 함수는 엔티티로 표현되지 않는다. raw 테이블은 GRANT 자체가 없어 매핑 시도가 권한 오류로
 * 끝난다.
 *
 * <p><strong>소유는 이 스토리가 아니다.</strong> 이 배선은 {@code SPEC-FDH-132-대시보드-백엔드}(FDH-157)가 «어드민 서버 첫 배선»으로
 * 자기 범위에 담았다. 2026-08-17 실측에서 그 코드가 아직 착지하지 않아(레포에 {@code crossdb} 패키지가 0개였다) 작품 등록이 필요한 만큼 먼저 세운
 * 것이며, FDH-157이 들어오면 그쪽이 이것을 재사용한다.
 *
 * <p><strong>{@code @Immutable}은 선택이 아니다.</strong> 빠뜨리면 Hibernate가 더티 체킹으로 뷰에 UPDATE를 시도하고, 어드민에 뷰
 * 쓰기 권한이 없어 <strong>런타임 권한 오류로만</strong> 드러난다. {@code ContractEntityRulesTest}가 그 실패를 빌드 시점으로 앞당긴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaRepositories(
    basePackages = "com.yris.admin.crossdb.guidegen.repository",
    entityManagerFactoryRef = "guideGenEntityManagerFactory",
    transactionManagerRef = "guideGenTransactionManager")
public class GuideGenJpaConfig {

  public static final String[] ENTITY_PACKAGES = {"com.yris.admin.crossdb.guidegen.entity"};

  @Bean
  public LocalContainerEntityManagerFactoryBean guideGenEntityManagerFactory(
      EntityManagerFactoryBuilder builder, @Qualifier("guideGenDataSource") DataSource dataSource) {
    return builder
        .dataSource(dataSource)
        .packages(ENTITY_PACKAGES)
        .properties(CrossDatabaseHibernateSettings.NO_CONNECTION_ON_BOOT)
        .build();
  }

  /** 조회 경계는 {@code @Transactional("guideGenTransactionManager", readOnly = true)}다(§5-2). */
  @Bean
  public JpaTransactionManager guideGenTransactionManager(
      @Qualifier("guideGenEntityManagerFactory") EntityManagerFactory entityManagerFactory) {
    return new JpaTransactionManager(entityManagerFactory);
  }
}
