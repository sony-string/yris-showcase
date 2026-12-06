package com.yris.admin.common.config;

import java.util.Map;
import org.hibernate.cfg.JdbcSettings;

/**
 * 크로스 DB EMF 셋({@link CoreJpaConfig}·{@link GuideGenJpaConfig}·{@link CowatchJpaConfig})이 기동 때 DB에
 * 연결하지 않게 하는 Hibernate 설정.
 *
 * <p><strong>크로스 풀의 lazy는 풀 설정만으로 지켜지지 않는다.</strong> Hibernate는 기본값으로 기동 때 연결을 하나 꺼내 JDBC 메타데이터를
 * 읽는다 — 방언과 DB 버전을 정하려고다. 그 순간 lazy 풀이 서서 유휴 최소치까지 채워지고, 연결을 못 얻으면 방언을 못 정해 EMF 생성이 실패하며 앱이 뜨지 않는다.
 * 운영 RDS 연결 한도에 걸린 배포가 이 경로로 롤백됐다.
 *
 * <p><strong>방언만 적어서는 연결이 사라지지 않는다.</strong> Hibernate 7은 메타데이터 접근이 허용돼 있으면 방언이 있어도 먼저 연결한다 — 방언을
 * 읽는 분기는 접근을 끈 경우에만 탄다. 그래서 셋을 함께 준다: 접근 끄기 · DB 이름 · DB 메이저 버전. 방언은 앞의 둘에서 정해진다. 방언 클래스를 {@code
 * hibernate.dialect}로 적어도 같은 방언이 서지만, Hibernate가 기동마다 «지워도 된다»는 경고를 남기고 그 말대로 지우면 방언을 못 정해 다시 기동이
 * 깨진다.
 *
 * <p><strong>버전은 운영 RDS 엔진 버전이다</strong>(yris-infra {@code modules/rds}의 {@code engine_version}).
 * 빼면 방언이 지원 최소 버전을 가정한다. 테스트 컨테이너(pg17)는 이보다 높아 이 버전 기준 SQL을 그대로 받는다. 운영 엔진을 올리면 이 값도 올린다 — 낮게 남으면
 * 새 기능을 못 쓸 뿐 운영이 모르는 SQL이 나가지는 않는다.
 *
 * <p>메타데이터를 안 읽어 바뀌는 런타임 기본값은 스크롤 결과셋 하나다(생성 키 받기는 방언 기본값이 켠다). 드라이버 지원 여부를 모르니 꺼지고, 크로스 DB 쿼리의
 * {@code scroll()}은 «Scrollable result sets are not enabled»로 실패한다 — 같은 코드가 자기 DB에서는 돈다. 지금 쓰는 곳은
 * 없고, 그 설정 키는 Hibernate 7에서 제거 예정이라 켜 두지 않는다.
 *
 * <p>자기 DB EMF({@link AdminJpaConfig})에는 주지 않는다. 자기 DB는 Flyway가 기동 때 어차피 붙고, 메타데이터에서 실제 버전을 읽는 편이
 * 정확하다.
 *
 * <p>{@code spring.jpa.hibernate.ddl-auto: none}도 같은 축이다. 그 값이 비면 Boot가 DDL 기본값을 정하려고 EMF마다 연결을 열어
 * 임베디드 DB인지 확인한다.
 */
final class CrossDatabaseHibernateSettings {

  /** {@code EntityManagerFactoryBuilder}의 EMF별 속성 — 공용 {@code spring.jpa.properties} 위에 덮인다. */
  static final Map<String, String> NO_CONNECTION_ON_BOOT =
      Map.of(
          JdbcSettings.ALLOW_METADATA_ON_BOOT, "false",
          JdbcSettings.JAKARTA_HBM2DDL_DB_NAME, "PostgreSQL",
          JdbcSettings.JAKARTA_HBM2DDL_DB_MAJOR_VERSION, "16");

  private CrossDatabaseHibernateSettings() {}
}
