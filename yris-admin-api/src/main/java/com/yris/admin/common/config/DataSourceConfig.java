package com.yris.admin.common.config;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 어드민만 5개 논리 DB에 직접 접근한다(D-37 2항 — 다중 DataSource + 단일 계정). 넷째 {@code yris_cowatch}는 같이보기 작품·회차
 * 수집(FDH-230, SD-15)이, 다섯째 {@code yris_chatbot}은 챗봇 기록 조회(FDH-356 — 읽기 전용)가 더했다.
 *
 * <p><strong>다섯 다 여기서 만든다.</strong> {@code DataSourceAutoConfiguration}은
 * {@code @ConditionalOnMissingBean({DataSource.class, XADataSource.class})}라, 크로스 DB DataSource를
 * 하나라도 등록하면 오토컨피그가 통째로 물러난다 — primary만 오토컨피그에 맡겨 두는 구성은 성립하지 않는다. 대신 {@code @Primary}를 붙이면
 * Flyway·JPA 오토컨피그가 그 빈을 집어 종전대로 동작한다.
 *
 * <p><strong>{@code @Primary}는 장식이 아니다.</strong> Flyway 오토컨피그는 {@code
 * ObjectProvider<DataSource>.getIfUnique()}로 datasource를 고른다 — 후보가 여럿인데 primary가 없으면 {@code null}이
 * 되고, Flyway는 {@code spring.datasource.url} 프로퍼티로 <em>새 커넥션을 열어</em> 마이그레이션한다. 그 폴백은 조용해서, 프로퍼티가
 * 바뀌는 순간 엉뚱한 DB에 이력 테이블이 생긴다. {@code CrossDatabaseWiringIT}가 "admin 외 DB에 {@code
 * flyway_schema_history}가 없다"를 단언하는 이유다.
 *
 * <p><strong>Flyway는 {@code yris_admin}에만 건다.</strong> 나머지 DB의 스키마 소유자는 yris-core-api·
 * yris-guide-generator·yris-cowatch-api·yris-chatbot-api이고, 어드민은 읽고 쓸 뿐 스키마를 관리하지 않는다(D-37 5항).
 *
 * <p><strong>여기에는 DataSource만 있다.</strong> {@code EntityManagerFactory}와 트랜잭션 매니저는 논리 DB별 JPA 설정이
 * 진다({@link AdminJpaConfig}·{@link CoreJpaConfig}·{@link GuideGenJpaConfig}·{@link
 * CowatchJpaConfig}) — {@code yris_chatbot}은 엔티티 없이 {@code JdbcClient}로만 읽어 그 짝이 없다. 그 빈들이
 * DataSource가 아니라 EMF에 묶이기 때문이다. 같은 함정이 그 층에서 한 번 더 반복된다는 것도 그쪽 문서에 적혀 있다: EMF를 직접 등록하는 순간 JPA
 * 오토컨피그가 물러나므로 자기 DB 몫까지 함께 세워야 한다.
 *
 * <p><strong>Hikari 설정도 풀마다 직접 바인딩한다.</strong> 오토컨피그가 물러나면 {@code spring.datasource.hikari.*} 바인딩도
 * 함께 사라진다 — 빌더로만 만든 풀은 Hikari 기본값(최대 10·유휴 최소 10)으로 서고 환경변수로도 못 바꾼다. 풀 4벌이면 태스크 하나가 40개를 쥐어, 운영 RDS
 * 연결 한도 위에서 롤링 배포의 두 태스크가 겹치는 순간 바닥난다. 그래서 각 HikariDataSource 빈에
 * {@code @ConfigurationProperties("…hikari")}를 달고, 값은 {@code application.yaml}이 정하며 인프라가 환경변수로 덮는다.
 */
@Configuration(proxyBeanMethods = false)
public class DataSourceConfig {

  // ─────────────────────────── yris_admin (primary) ───────────────────────────

  /** 인프라(ECS 태스크 정의)가 주입하는 {@code SPRING_DATASOURCE_*} 키를 그대로 쓴다. */
  @Bean
  @Primary
  @ConfigurationProperties("spring.datasource")
  DataSourceProperties adminDataSourceProperties() {
    return new DataSourceProperties();
  }

  /** 자기 DB다 — 없으면 뜰 이유가 없으므로 부팅 시 즉시 실패한다(Hikari 기본 동작 유지). 풀 설정은 Boot 표준 키 그대로다. */
  @Bean
  @Primary
  @ConfigurationProperties("spring.datasource.hikari")
  HikariDataSource adminDataSource(
      @Qualifier("adminDataSourceProperties") DataSourceProperties properties) {
    return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
  }

  // ─────────────────────────── yris_core ───────────────────────────

  @Bean
  @ConfigurationProperties("yris.datasource.core")
  DataSourceProperties coreDataSourceProperties() {
    return new DataSourceProperties();
  }

  /**
   * 남의 DB라 로컬에 늘 있으리라 가정하지 않는다.
   *
   * <p>{@code initializationFailTimeout = -1}은 부팅 시 커넥션 획득 실패를 앱 기동 실패로 만들지 않는다 — core 테이블을 쓰지 않는
   * 작업자가 4개 DB를 모두 갖출 필요가 없어진다. 대가는 실패 시점이 <em>첫 사용 지점</em>으로 미뤄진다는 것이다.
   *
   * <p>lazy는 이 값 하나로 지켜지지 않는다 — 기동 때 풀에서 연결을 하나라도 꺼내면 풀이 그 자리에서 선다. 같은 DB의 EMF가 기동 때 연결하지 않게 하는 짝은
   * {@link CrossDatabaseHibernateSettings}다.
   *
   * <p>풀 설정({@code yris.datasource.core.hikari.*})은 이 메서드가 돌려준 뒤 바인딩된다. 위 {@code -1}은 프로퍼티에 {@code
   * initialization-fail-timeout}이 없을 때의 값이다. 아래 두 크로스 풀도 같다.
   */
  @Bean
  @ConfigurationProperties("yris.datasource.core.hikari")
  HikariDataSource coreDataSource(
      @Qualifier("coreDataSourceProperties") DataSourceProperties properties) {
    HikariDataSource dataSource =
        properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    dataSource.setInitializationFailTimeout(-1);
    return dataSource;
  }

  // ─────────────────────────── yris_guide_gen ───────────────────────────

  @Bean
  @ConfigurationProperties("yris.datasource.guide-gen")
  DataSourceProperties guideGenDataSourceProperties() {
    return new DataSourceProperties();
  }

  @Bean
  @ConfigurationProperties("yris.datasource.guide-gen.hikari")
  HikariDataSource guideGenDataSource(
      @Qualifier("guideGenDataSourceProperties") DataSourceProperties properties) {
    HikariDataSource dataSource =
        properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    dataSource.setInitializationFailTimeout(-1);
    return dataSource;
  }

  // ─────────────────────────── yris_cowatch ───────────────────────────

  @Bean
  @ConfigurationProperties("yris.datasource.cowatch")
  DataSourceProperties cowatchDataSourceProperties() {
    return new DataSourceProperties();
  }

  /**
   * 같이보기 작품·회차 표(FDH-230). 스키마 소유자는 yris-cowatch-api이고 어드민은 쓰기만 한다(SD-15).
   *
   * <p>다른 크로스 DB 풀처럼 lazy다 — 운영 표는 cowatch-api 첫 운영 배포 때 생기므로(ARCH §11), 그 전에 다른 일로 어드민이 배포돼도 기동은
   * 되고 같이보기 엔드포인트만 첫 사용에서 실패한다(SPEC §6.5).
   */
  @Bean
  @ConfigurationProperties("yris.datasource.cowatch.hikari")
  HikariDataSource cowatchDataSource(
      @Qualifier("cowatchDataSourceProperties") DataSourceProperties properties) {
    HikariDataSource dataSource =
        properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    dataSource.setInitializationFailTimeout(-1);
    return dataSource;
  }

  // ─────────────────────────── yris_chatbot ───────────────────────────

  @Bean
  @ConfigurationProperties("yris.datasource.chatbot")
  DataSourceProperties chatbotDataSourceProperties() {
    return new DataSourceProperties();
  }

  /**
   * 챗봇 기록 조회(FDH-356). 스키마 소유자는 yris-chatbot-api이고 어드민은 읽기만 한다(ARCH-FDH-356 §6 D-1).
   *
   * <p>운영 RDS를 챗봇 답변과 나눠 쓰므로 어드민 조회가 답변을 늦추지 않게 묶는다(PRD NFR-2): 최대 2개 · 읽기 전용 · 연결마다 {@code
   * statement_timeout} 3초. 값은 전부 {@code yris.datasource.chatbot.hikari.*}다. 다른 크로스 풀처럼 lazy라 챗봇 DB가
   * 없어도 앱은 뜨고 챗봇 기록 API만 503이다.
   */
  @Bean
  @ConfigurationProperties("yris.datasource.chatbot.hikari")
  HikariDataSource chatbotDataSource(
      @Qualifier("chatbotDataSourceProperties") DataSourceProperties properties) {
    HikariDataSource dataSource =
        properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    dataSource.setInitializationFailTimeout(-1);
    return dataSource;
  }

  /** 챗봇 기록 읽기의 창구 — 필터마다 달라지는 커서 SQL을 직접 써야 어느 인덱스를 타는지 읽힌다(ARCH-FDH-356 §6 D-1). */
  @Bean
  JdbcClient chatbotJdbcClient(@Qualifier("chatbotDataSource") DataSource dataSource) {
    return JdbcClient.create(dataSource);
  }

  /**
   * 파이프라인 계약 <strong>함수</strong> 호출의 창구.
   *
   * <p>GRANT가 {@code contract} 스키마의 뷰·함수에만 있다(FDH-9 계약) — raw 테이블 매핑은 권한 오류로 끝난다. 그 GRANT 안에서도 수단은
   * 둘로 갈린다: <strong>뷰 읽기는 {@code GuideGenJpaConfig}가 세운 EMF 위의 읽기 전용 엔티티</strong>이고, 함수 호출은 엔티티로
   * 표현되지 않으므로 여기 남는다({@code cross-database.md} §5-2).
   */
  @Bean
  JdbcClient guideGenJdbcClient(@Qualifier("guideGenDataSource") DataSource dataSource) {
    return JdbcClient.create(dataSource);
  }
}
