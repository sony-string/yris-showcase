package com.yris.core.architecture;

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
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;

/**
 * backend-module.md §3 구조 룰 8종. 룰 내용의 정본은 그 문서이며 여기서 발명·추가하지 않는다.
 *
 * <p>게이팅 관련 룰은 전역 미결(D-16 · backend-module.md 미결 #3)이라 작성하지 않는다.
 *
 * <p><strong>{@code allowEmptyShould(true)}는 금지 룰 한 곳에만 남는다</strong>: {@code @Transactional} 메서드
 * 위치를 보는 {@code noMethods}다. 금지 룰은 대상이 비면 위반도 0이라 완화 없이도 참이고, 완화는 "대상 0건" 예외를 막기 위한 형식일 뿐 검사 강도를
 * 낮추지 않는다. 나머지 룰은 검사하는 구획마다 실물이 있어 대상이 비면 그 자체가 이상이므로 완화하지 않는다.
 *
 * <p>내부/외부 명명 룰은 룰 객체를 패키지 가시 정적 메서드로 만든다 — 위반 표본으로 룰이 실제로 깨지는지 보는 {@link
 * NamingRuleCounterExampleTest}가 같은 룰 객체를 검사해야, 두 테스트가 서로 다른 표현을 보고 함께 초록인 일이 없다.
 */
class ArchitectureRulesTest {

  private static JavaClasses classesUnderTest;

  @BeforeAll
  static void importMainClasses() {
    classesUnderTest = MainClasses.importAll();
  }

  @Test
  @DisplayName("룰 1 — 레이어 의존 방향 강제")
  void layerDependencyDirection() {
    ArchRule rule =
        layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer("Controller")
            .definedBy("..controller..")
            .layer("ApiDto")
            .definedBy("..dto.api..")
            .layer("Interdomain")
            .definedBy("..dto.interdomain..")
            .layer("Service")
            .definedBy("..service..")
            .layer("Repository")
            .definedBy("..repository..")
            .layer("Entity")
            .definedBy("..entity..")
            .layer("Common")
            .definedBy("..common..")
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

    // 금지 룰이라 대상이 비어도 참이다 — 완화는 「대상 0건」 예외를 막는 형식일 뿐 검사를 약하게 하지 않는다.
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
    internalControllerNaming().check(classesUnderTest);
    externalControllerNaming().check(classesUnderTest);
  }

  @Test
  @DisplayName("룰 8 — 내부/외부 API DTO 명명 강제")
  void apiDtoNamingByBoundary() {
    internalApiDtoNaming().check(classesUnderTest);
    externalApiDtoNaming().check(classesUnderTest);
  }

  /**
   * {@code controller.internal}의 컨트롤러는 이름이 {@code InternalController}로 끝난다.
   *
   * <p>대상을 {@code @Controller}로 메타 애너테이션된 최상위 클래스로 좁힌다({@code @RestController} 포함,
   * {@code @RestControllerAdvice}는 아님) — 컨트롤러 옆의 보조 클래스까지 이름을 강제하지 않기 위해서다.
   */
  static ArchRule internalControllerNaming() {
    return classes()
        .that()
        .resideInAPackage("..controller.internal..")
        .and()
        .areTopLevelClasses()
        .and()
        .areMetaAnnotatedWith(Controller.class)
        .should()
        .haveSimpleNameEndingWith("InternalController");
  }

  /**
   * {@code controller.internal} 밖에는 이름이 {@code InternalController}로 끝나는 클래스가 없다.
   *
   * <p>외부 구획뿐 아니라 {@code controller} 바로 아래나 {@code controller.internals} 같은 이웃 이름도 막는다. 내부 포트 가드는
   * 위치로 내부 API를 알아보므로, 내부 API를 구획 밖에 잘못 두면 공개 포트로 열린다 — 이름과 위치가 어긋나면 빌드에서 멈춘다. 긍정형 (「밖이면 {@code
   * Controller}로 끝나야 한다」)이 아니라 부정형인 것은 외부 구획에 컨트롤러가 아닌 보조 클래스(예외 어드바이스·본문 판독기)가 있어서다.
   */
  static ArchRule externalControllerNaming() {
    return noClasses()
        .that()
        .resideOutsideOfPackage("..controller.internal..")
        .should()
        .haveSimpleNameEndingWith("InternalController");
  }

  /** {@code dto.api.internal}의 최상위 타입은 {@code InternalRequest} 또는 {@code InternalResponse}로 끝난다. */
  static ArchRule internalApiDtoNaming() {
    return classes()
        .that()
        .resideInAPackage("..dto.api.internal..")
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameEndingWith("InternalRequest")
        .orShould()
        .haveSimpleNameEndingWith("InternalResponse");
  }

  /**
   * {@code dto.api.external}에는 {@code InternalRequest}·{@code InternalResponse}로 끝나는 타입이 없다.
   *
   * <p>컨트롤러 명명 룰과 같은 이유로 부정형이다 — external에는 요청·응답이 아닌 값 타입(본문 문자열 정규화 등)이 있다.
   */
  static ArchRule externalApiDtoNaming() {
    return noClasses()
        .that()
        .resideInAPackage("..dto.api.external..")
        .should()
        .haveSimpleNameEndingWith("InternalRequest")
        .orShould()
        .haveSimpleNameEndingWith("InternalResponse");
  }

  private static ArchRule suffixRule(String packageIdentifier, String suffix) {
    return classes()
        .that()
        .resideInAPackage(packageIdentifier)
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameEndingWith(suffix);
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
