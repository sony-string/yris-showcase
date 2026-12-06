package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code @Transactional}은 트랜잭션 매니저 이름을 반드시 명시해야 한다.
 *
 * <p>이 레포는 논리 DB 3개에 각각 트랜잭션 매니저를 둔다(D-37 2항 · {@code
 * com.yris.admin.common.config.DataSourceConfig}). 이름을 생략하면 primary({@code yris_admin})에 붙으므로,
 * {@code yris_core}·{@code yris_guide_gen} 쓰기가 <strong>엉뚱한 트랜잭션에 묶인 채 조용히 성공</strong>한다 — 예외도 나지 않고
 * 롤백 경계만 틀어져서, 사람이 리뷰에서 놓치면 그대로 굳는다.
 *
 * <p>단일 DB 서비스(yris-core-api 등)에는 없는 이 레포 고유의 위험이라 룰로 막는다. 구조 룰 8종({@link ArchitectureRulesTest})과는
 * 근거가 다른 별개 축이다.
 */
class TransactionManagerNamingTest {

  /**
   * 이름 없는 {@code @Transactional} 부착을 가리키는 술어.
   *
   * <p>{@code beAnnotatedWith}의 술어는 <strong>부착된 어노테이션</strong>을 받는다(부착 대상이 아니다). 그래서 타입 검사와 속성 검사를
   * 이 한 술어가 함께 한다.
   */
  private static final DescribedPredicate<JavaAnnotation<?>> UNNAMED_TRANSACTIONAL =
      new DescribedPredicate<>("트랜잭션 매니저 이름 없는 @Transactional") {
        @Override
        public boolean test(JavaAnnotation<?> annotation) {
          return annotation.getRawType().isEquivalentTo(Transactional.class)
              && hasNoManagerName(annotation);
        }
      };

  @Test
  @DisplayName("클래스에 붙는 @Transactional 은 트랜잭션 매니저 이름을 명시해야 한다")
  void classLevelTransactionalNamesItsManager() {
    noClasses()
        .should()
        .beAnnotatedWith(UNNAMED_TRANSACTIONAL)
        .as(
            "@Transactional(\"coreTransactionManager\") 처럼 이름을 명시하라 — "
                + "생략하면 primary(yris_admin)에 붙어 크로스 DB 쓰기가 엉뚱한 트랜잭션에 묶인다")
        .allowEmptyShould(true)
        .check(MainClasses.importAll());
  }

  @Test
  @DisplayName("메서드에 붙는 @Transactional 도 트랜잭션 매니저 이름을 명시해야 한다")
  void methodLevelTransactionalNamesItsManager() {
    noMethods()
        .should()
        .beAnnotatedWith(UNNAMED_TRANSACTIONAL)
        .as(
            "@Transactional(\"coreTransactionManager\") 처럼 이름을 명시하라 — "
                + "생략하면 primary(yris_admin)에 붙어 크로스 DB 쓰기가 엉뚱한 트랜잭션에 묶인다")
        .allowEmptyShould(true)
        .check(MainClasses.importAll());
  }

  /**
   * 룰이 대상을 실제로 인식하는지 스스로 확인한다.
   *
   * <p>위 두 룰은 금지 룰이라 <strong>대상이 0건이어도 통과</strong>한다 — 술어가 망가져 아무것도 못 잡는 상태와 구분되지 않는다. 그래서 이 테스트 파일
   * 안의 픽스처로 술어가 이름 없는 부착을 잡고 이름 있는 부착은 놓아주는지 단언한다.
   */
  @Test
  @DisplayName("룰의 술어가 이름 없는 부착만 잡는다(픽스처 자체 검증)")
  void predicateCatchesOnlyUnnamedTransactional() {
    methods()
        .that()
        .areDeclaredInClassesThat()
        .haveSimpleName(NamedTransactionalProbe.class.getSimpleName())
        .should()
        .notBeAnnotatedWith(UNNAMED_TRANSACTIONAL)
        .as("이름을 명시한 부착은 위반이 아니다")
        .check(TestClasses.importAll());

    methods()
        .that()
        .areDeclaredInClassesThat()
        .haveSimpleName(UnnamedTransactionalProbe.class.getSimpleName())
        .should()
        .beAnnotatedWith(UNNAMED_TRANSACTIONAL)
        .as("이름을 생략한 부착은 반드시 잡혀야 한다")
        .check(TestClasses.importAll());
  }

  private static boolean hasNoManagerName(JavaAnnotation<?> transactional) {
    String value = stringOf(transactional, "value");
    String transactionManager = stringOf(transactional, "transactionManager");
    return value.isBlank() && transactionManager.isBlank();
  }

  private static String stringOf(JavaAnnotation<?> annotation, String property) {
    return annotation.get(property).map(Object::toString).orElse("");
  }

  /** 픽스처 — 이름을 명시한 정상 사용. */
  static final class NamedTransactionalProbe {
    @Transactional("coreTransactionManager")
    void writesToCore() {}
  }

  /** 픽스처 — 룰이 잡아야 하는 사용. */
  static final class UnnamedTransactionalProbe {
    @Transactional
    void writesToWhoKnows() {}
  }
}
