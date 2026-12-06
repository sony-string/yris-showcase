package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.yris.admin.common.config.AdminJpaConfig;
import com.yris.admin.common.config.CoreJpaConfig;
import com.yris.admin.common.config.CowatchJpaConfig;
import com.yris.admin.common.config.GuideGenJpaConfig;
import jakarta.persistence.Entity;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code @Entity}는 논리 DB 네 갈래 중 정확히 하나에 속해야 한다.
 *
 * <p>이 레포는 논리 DB 네 개를 직접 쓴다. 엔티티가 어느 DB에 매핑되는지는 <strong>패키지 이름</strong>이 정하고, 스캔 대상은 접두어 매칭이라 세 목록이
 * 서로를 포함하지 않는 형제여야 갈린다 — 자기 DB 엔티티는 도메인 아래에, 남의 DB 것은 {@code crossdb} 아래 논리 DB별로 둔다({@code
 * yris-docs/context/backend/cross-database.md}).
 *
 * <p><strong>빠뜨려도 예외가 나지 않는 것이 이 룰의 존재 이유다.</strong> 어느 목록에도 안 잡힌 엔티티는 매핑만 없는 채로 부팅에 성공하고, 그 사실은 첫
 * 조회가 "테이블 없음"으로 터질 때에야 드러난다. 세 목록 사이에 걸치면 어느 DataSource로 가는지가 빈 등록 순서에 좌우된다.
 */
class EntityPackageTest {

  private static final String CROSS_DATABASE_ROOT = MainClasses.BASE_PACKAGE + ".crossdb";

  /**
   * 네 EMF가 실제로 스캔하는 패키지 전량 — <strong>배선 상수를 그대로 읽는다</strong>.
   *
   * <p>여기서 목록을 따로 적으면 룰과 배선이 갈릴 수 있다. 갈리는 방향이 위험한 쪽이 하나 있다: 룰은 «도메인 아래 {@code entity}면 통과»로 넓고 배선은
   * 나열이라 좁을 때, <strong>새 도메인의 엔티티가 룰을 통과하면서 어느 EMF에도 안 잡힌다.</strong> 그 엔티티는 매핑만 없는 채 부팅에 성공하고 첫
   * 조회에서 터진다 — 이 룰이 막으려는 실패 모드 그 자체다. 그래서 룰이 보는 것과 EMF가 보는 것을 같은 문자열로 고정한다.
   */
  private static final List<String> SCANNED_ENTITY_PACKAGES =
      Stream.of(
              AdminJpaConfig.ENTITY_PACKAGES,
              CoreJpaConfig.ENTITY_PACKAGES,
              GuideGenJpaConfig.ENTITY_PACKAGES,
              CowatchJpaConfig.ENTITY_PACKAGES)
          .flatMap(Arrays::stream)
          .toList();

  @Test
  @DisplayName("@Entity는 자기 DB 도메인이거나 남의 DB 축 하나에만 속한다")
  void everyEntityBelongsToExactlyOneDatabase() {
    classes()
        .that()
        .areAnnotatedWith(Entity.class)
        .should(BELONG_TO_EXACTLY_ONE_DATABASE)
        .check(MainClasses.importAll());
  }

  /**
   * 룰의 판정 자체가 맞는지 확인한다.
   *
   * <p>위 룰은 대상 엔티티가 전부 제자리에 있으면 통과한다 — 판정이 망가져 아무것도 못 잡는 상태와 구분되지 않는다. 그래서 잘못 놓인 자리를 실제로 걸러내는지 여기서
   * 따로 본다.
   */
  @Test
  @DisplayName("판정이 제자리와 잘못 놓인 자리를 가른다(자체 검증)")
  void distinguishesMisplacedPackages() {
    assertThat(mappingDatabaseCount(MainClasses.BASE_PACKAGE + ".auth.entity")).isOne();
    assertThat(mappingDatabaseCount(CROSS_DATABASE_ROOT + ".core.entity")).isOne();
    assertThat(mappingDatabaseCount(CROSS_DATABASE_ROOT + ".guidegen.entity")).isOne();
    assertThat(mappingDatabaseCount(CROSS_DATABASE_ROOT + ".cowatch.entity")).isOne();

    // 도메인 없이 루트 직속, 공용 패키지, 논리 DB를 안 가른 crossdb 직속, entity 아닌 레이어.
    assertThat(mappingDatabaseCount(MainClasses.BASE_PACKAGE + ".entity")).isZero();
    assertThat(mappingDatabaseCount(MainClasses.BASE_PACKAGE + ".common.entity")).isZero();
    assertThat(mappingDatabaseCount(CROSS_DATABASE_ROOT + ".entity")).isZero();
    assertThat(mappingDatabaseCount(MainClasses.BASE_PACKAGE + ".auth.service")).isZero();
  }

  /** 이 패키지를 스캔 대상으로 삼는 논리 DB의 수. 정확히 1이어야 한다. */
  private static long mappingDatabaseCount(String packageName) {
    return SCANNED_ENTITY_PACKAGES.stream().filter(packageName::equals).count();
  }

  private static final ArchCondition<JavaClass> BELONG_TO_EXACTLY_ONE_DATABASE =
      new ArchCondition<>("논리 DB 네 갈래 중 정확히 하나의 스캔 대상이어야 한다") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          long databases = mappingDatabaseCount(item.getPackageName());
          if (databases == 1) {
            return;
          }
          String reason =
              databases == 0
                  ? "어느 논리 DB의 스캔 대상도 아니다 — 매핑 없이 부팅에 성공하고 첫 조회에서 터진다"
                  : "두 논리 DB의 스캔 대상에 함께 걸린다 — 어느 DataSource로 가는지가 빈 등록 순서에 좌우된다";
          events.add(
              SimpleConditionEvent.violated(
                  item,
                  "%s 는 %s. 자기 DB 엔티티는 <도메인>.entity 에, 남의 DB 엔티티는 crossdb.<논리 DB>.entity 에 둔다."
                      .formatted(item.getName(), reason)));
        }
      };
}
