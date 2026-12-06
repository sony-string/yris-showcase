package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * backend-module.md §3 구조 룰 8종. 룰 내용의 정본은 그 문서이며 여기서 발명·추가하지 않는다.
 *
 * <p>게이팅 관련 룰은 전역 미결(D-16 · backend-module.md 미결 #3)이라 작성하지 않는다.
 *
 * <p><strong>스캐폴딩 완화({@code allowEmptyShould(true)})는 걷었다</strong>: 첫 도메인 패키지가 생기면서 룰 8종이 실제 대상을
 * 얻었고, 완화를 회수하라고 지시하던 가드 테스트도 함께 지웠다. 남은 자리는 두 부류뿐이고 둘 다 "아무것도 검사하지 않으면서 초록"이 성립하지 않는다:
 *
 * <ul>
 *   <li><strong>금지 룰</strong>({@code noClasses}·{@code noMethods}) — 완화가 끄는 것은 "대상이 0건이면 실패"라는 기본
 *       동작 하나뿐이고, 대상이 비면 위반도 0이라 검사 강도는 그대로다.
 *   <li><strong>실물이 없는 구획</strong>({@code dto.interdomain.query}·{@code controller.internal}·{@code
 *       dto.api.internal}) — 조회 계약도 인터-MSA 호출도 이 서비스에 없다. 그 구획에 첫 클래스가 들어오는 순간 룰이 스스로 대상을 얻는다.
 * </ul>
 */
class ArchitectureRulesTest {

  private static JavaClasses classesUnderTest;

  @BeforeAll
  static void importMainClasses() {
    classesUnderTest = MainClasses.importAll();
  }

  /**
   * 레이어 식별자를 <strong>베이스 패키지로 한정</strong>한다.
   *
   * <p>{@code ..repository..} 같은 맨 패턴은 우리 코드만 가리키지 않는다 — 스프링 자신의 {@code
   * org.springframework.data.jpa.repository.support}도 그 패턴에 걸린다. 그러면
   * {@code @EnableJpaRepositories}가 애노테이션 기본값으로 물고 오는 타입들 때문에 {@code common.config}가 «Repository
   * 레이어에 접근»한 것으로 판정된다. 레이어는 이 애플리케이션의 축이므로 남의 패키지가 그 이름을 쓴다고 해서 같은 레이어가 되지 않는다.
   */
  @Test
  @DisplayName("룰 1 — 레이어 의존 방향 강제")
  void layerDependencyDirection() {
    ArchRule rule =
        layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer("Controller")
            .definedBy(MainClasses.BASE_PACKAGE + "..controller..")
            .layer("ApiDto")
            .definedBy(MainClasses.BASE_PACKAGE + "..dto.api..")
            .layer("Interdomain")
            .definedBy(MainClasses.BASE_PACKAGE + "..dto.interdomain..")
            .layer("Service")
            .definedBy(MainClasses.BASE_PACKAGE + "..service..")
            .layer("Repository")
            .definedBy(MainClasses.BASE_PACKAGE + "..repository..")
            .layer("Entity")
            .definedBy(MainClasses.BASE_PACKAGE + "..entity..")
            .layer("Common")
            .definedBy(MainClasses.BASE_PACKAGE + "..common..")
            .whereLayer("Controller")
            .mayNotBeAccessedByAnyLayer()
            .whereLayer("ApiDto")
            .mayOnlyBeAccessedByLayers("Controller")
            .whereLayer("Interdomain")
            .mayOnlyBeAccessedByLayers("Controller", "Service")
            .whereLayer("Service")
            .mayOnlyBeAccessedByLayers("Controller", "Service")
            .whereLayer("Repository")
            .mayOnlyBeAccessedByLayers("Service")
            .whereLayer("Entity")
            .mayOnlyBeAccessedByLayers("Service", "Repository")
            .whereLayer("Common")
            .mayNotAccessAnyLayer();

    rule.check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 2 — @Transactional은 ..service..에만")
  void transactionalOnlyInService() {
    classes()
        .that()
        .areAnnotatedWith(Transactional.class)
        .should()
        .resideInAPackage("..service..")
        .check(classesUnderTest);

    // 금지 룰이라 대상이 비어도 참이다 — 지금은 트랜잭션 경계를 클래스 단위로만 선언해
    // 메서드 부착분이 0건이고, 메서드에 붙는 순간 이 룰이 대상을 얻는다.
    noMethods()
        .that()
        .areAnnotatedWith(Transactional.class)
        .should()
        .beDeclaredInClassesThat()
        .resideOutsideOfPackage("..service..")
        .allowEmptyShould(true)
        .check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 3 — @Entity 타입을 controller·dto에 노출 금지")
  void entityNotExposedToControllerOrDto() {
    noClasses()
        .that()
        .resideInAnyPackage("..controller..", "..dto..")
        .should()
        .dependOnClassesThat()
        .areAnnotatedWith(Entity.class)
        .check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 4 — entity에 public setter 금지")
  void entityHasNoPublicSetter() {
    noMethods()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage("..entity..")
        .and()
        .arePublic()
        .should()
        .haveNameMatching("set[A-Z].*")
        .check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 5 — 도메인 크로스 참조는 service만, 대상은 service·dto.interdomain만")
  void crossDomainReferenceOnlyViaService() {
    classes().should(CROSS_DOMAIN_ONLY_VIA_SERVICE).check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 6 — dto.interdomain 최상위 타입은 record + 서브패키지별 suffix")
  void interdomainContractShape() {
    classes()
        .that()
        .resideInAPackage("..dto.interdomain..")
        .and()
        .areTopLevelClasses()
        .should()
        .beRecords()
        .check(classesUnderTest);

    suffixRule("..dto.interdomain.command..", "Command").check(classesUnderTest);
    suffixRule("..dto.interdomain.query..", "Query").check(classesUnderTest);
    suffixRule("..dto.interdomain.result..", "Result").check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 7 — 내부/외부 controller 명명 강제")
  void controllerNamingByBoundary() {
    prefixRule("..controller.internal..").check(classesUnderTest);
    noPrefixRule("..controller.external..").check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 8 — 내부/외부 API DTO 명명 강제")
  void apiDtoNamingByBoundary() {
    prefixRule("..dto.api.internal..").check(classesUnderTest);
    noPrefixRule("..dto.api.external..").check(classesUnderTest);
  }

  // 아래 세 헬퍼는 실물이 없는 구획에도 쓰이므로 완화를 남긴다. 그 구획에 첫 클래스가 들어오면 대상이
  // 생기고, 그때부터는 완화가 아무것도 눈감아 주지 않는다.
  // TODO 도메인 간 조회 계약·내부 컨트롤러·내부 API DTO 중 첫 클래스가 생기면 그 구획의 완화를 걷는다.

  private static ArchRule suffixRule(String packageIdentifier, String suffix) {
    return classes()
        .that()
        .resideInAPackage(packageIdentifier)
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameEndingWith(suffix)
        .allowEmptyShould(true);
  }

  private static ArchRule prefixRule(String packageIdentifier) {
    return classes()
        .that()
        .resideInAPackage(packageIdentifier)
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameStartingWith("Internal")
        .allowEmptyShould(true);
  }

  private static ArchRule noPrefixRule(String packageIdentifier) {
    return noClasses()
        .that()
        .resideInAPackage(packageIdentifier)
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameStartingWith("Internal")
        .allowEmptyShould(true);
  }

  private static final ArchCondition<JavaClass> CROSS_DOMAIN_ONLY_VIA_SERVICE =
      new ArchCondition<>(
          "다른 도메인 패키지를 참조한다면 ..service..에서만, 대상은 그 도메인의 ..service.. 또는 ..dto.interdomain..이어야 한다") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          Optional<String> sourceDomain = MainClasses.domainOf(item);
          if (sourceDomain.isEmpty()) {
            return;
          }
          for (Dependency dependency : item.getDirectDependenciesFromSelf()) {
            JavaClass target = dependency.getTargetClass();
            Optional<String> targetDomain = MainClasses.domainOf(target);
            if (targetDomain.isEmpty() || targetDomain.get().equals(sourceDomain.get())) {
              continue;
            }
            boolean sourceIsService = MainClasses.hasSegment(item, "service");
            boolean targetIsAllowed =
                MainClasses.hasSegment(target, "service") || MainClasses.hasInterdomainDto(target);
            if (!sourceIsService || !targetIsAllowed) {
              events.add(SimpleConditionEvent.violated(item, dependency.getDescription()));
            }
          }
        }
      };
}
