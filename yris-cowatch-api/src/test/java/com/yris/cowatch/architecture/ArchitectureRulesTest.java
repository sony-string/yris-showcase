package com.yris.cowatch.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Schedules;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 구조 룰 8종. 룰 내용의 정본은 {@code yris-docs/context/backend/backend-module.md}이며 여기서 발명·추가하지 않는다.
 *
 * <p>게이팅 관련 룰은 전역 미결이라 작성하지 않는다.
 *
 * <p>내부/외부 명명 룰(controller·{@code dto.api})은 문서대로 <strong>접미</strong>를 본다 — {@code
 * GuideInternalController}·{@code GuideDetailInternalRequest}. yris-core-api는 같은 룰을 접두({@code
 * Internal…})로 검사하지만 문서와 어긋난 쪽은 그 코드다.
 *
 * <p><strong>스캐폴딩 완화({@code allowEmptyShould(true)})는 걷었다</strong>: 첫 도메인 패키지({@code chat})가 생기면서
 * 룰이 실제 대상을 얻었고, 완화를 회수하라고 지시하던 가드 테스트도 함께 지웠다. 남은 자리는 두 부류뿐이고 둘 다 "아무것도 검사하지 않으면서 초록"이 성립하지 않는다:
 *
 * <ul>
 *   <li><strong>금지 룰</strong>({@code noClasses}·{@code noMethods}) — 완화가 끄는 것은 "대상이 0건이면 실패"라는 기본
 *       동작 하나뿐이고, 대상이 비면 위반도 0이라 검사 강도는 그대로다.
 *   <li><strong>실물이 없는 구획</strong>({@code controller.internal}·{@code dto.api.internal}) — 이 서비스가
 *       내주는 서비스 간 API가 아직 없다. 그 구획에 첫 클래스가 들어오는 순간 룰이 스스로 대상을 얻는다.
 * </ul>
 *
 * <p>repository·entity·클래스 수준 {@code @Transactional}은 방 도메인이 실물을 넣어 완화를 걷었다.
 *
 * <p>구조 룰 8종 밖에 이 서비스의 스택 규칙을 함께 둔다 — 메서드·클래스의 {@code @Scheduled}·{@code @Async}와 켜는 스위치
 * ({@code @EnableScheduling}·{@code @EnableAsync}) 금지, 실행기·스케줄러를 돌려주는 {@code @Bean}과 그것을 구현한 컴포넌트
 * 금지. 실시간 연결이 WebSocket 브로커를 켜면 {@code @Scheduled}는 브로커 스케줄러(하트비트와 같은 스레드)로 가서 DB·Redis 장애 때 주기 작업이
 * 하트비트를 밀어내고, 실행기 빈을 두면 Boot 기본 작업 실행기가 물러난다. 주기·비동기 일은 그 일을 가진 빈이 자기 스레드를 켜고 끈다(기록 반영·로비 대조·요약
 * 투영).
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

  /** 룰 1은 레이어에 속한 패키지만 보므로 도메인의 설정 패키지(예: 접속 상태 설정)는 잡지 못한다. 공통 포트는 접속 상태가 구현하고 공통은 그 구현을 모른다. */
  @Test
  @DisplayName("공통 패키지는 접속 상태 도메인의 어떤 패키지도 참조하지 않는다")
  void commonDoesNotReferencePresence() {
    noClasses()
        .that()
        .resideInAPackage(MainClasses.BASE_PACKAGE + ".common..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage(MainClasses.BASE_PACKAGE + ".presence..")
        .check(classesUnderTest);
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

  /**
   * 부정형은 {@code controller.internal} 구획 밖 전체를 본다({@code controller.external}·{@code controller} 바로
   * 아래·{@code controller.internals} 같은 이웃 이름 포함). 내부 API를 구획 밖에 두면 내부 포트 가드가 그것을 내부로 보지 못해 공개 포트로
   * 열리므로, 이름과 위치가 어긋나면 빌드에서 막는다.
   */
  @Test
  @DisplayName("룰 7 — 내부/외부 controller 명명 강제")
  void controllerNamingByBoundary() {
    suffixRule("..controller.internal..", "InternalController").check(classesUnderTest);

    classes()
        .that()
        .resideInAPackage("..controller.external..")
        .and()
        .areTopLevelClasses()
        .should()
        .haveSimpleNameEndingWith("Controller")
        .check(classesUnderTest);

    noClasses()
        .that()
        .resideOutsideOfPackage("..controller.internal..")
        .should()
        .haveSimpleNameEndingWith("InternalController")
        .check(classesUnderTest);
  }

  /** 룰 7과 같이 external은 "{@code Request}/{@code Response} 접미 ∧ {@code Internal…} 접미 아님"으로 표현한다. */
  @Test
  @DisplayName("룰 8 — 내부/외부 API DTO 명명 강제")
  void apiDtoNamingByBoundary() {
    classes()
        .that()
        .resideInAPackage("..dto.api.internal..")
        .and()
        .areTopLevelClasses()
        .should(haveSimpleNameEndingWithEither("InternalRequest", "InternalResponse"))
        .allowEmptyShould(true)
        .check(classesUnderTest);

    classes()
        .that()
        .resideInAPackage("..dto.api.external..")
        .and()
        .areTopLevelClasses()
        .should(haveSimpleNameEndingWithEither("Request", "Response"))
        .andShould()
        .haveSimpleNameNotEndingWith("InternalRequest")
        .andShould()
        .haveSimpleNameNotEndingWith("InternalResponse")
        .check(classesUnderTest);
  }

  private static final ArchCondition<JavaMethod> NOT_RETURN_EXECUTOR_OR_SCHEDULER =
      new ArchCondition<>("not return an Executor, TaskScheduler or TaskExecutor") {
        @Override
        public void check(JavaMethod item, ConditionEvents events) {
          JavaClass returned = item.getRawReturnType();
          if (returned.isAssignableTo(Executor.class)
              || returned.isAssignableTo(TaskScheduler.class)
              || returned.isAssignableTo(TaskExecutor.class)) {
            events.add(SimpleConditionEvent.violated(item, item.getFullName() + " 가 실행기 빈이다"));
          }
        }
      };

  // 한 메서드에 @Scheduled를 두 번 달면 컴파일러가 컨테이너 @Schedules 하나로 묶는다 — @Scheduled만 보면 놓친다.
  static final ArchRule NO_SCHEDULED_OR_ASYNC_METHODS =
      noMethods()
          .should()
          .beMetaAnnotatedWith(Scheduled.class)
          .orShould()
          .beMetaAnnotatedWith(Schedules.class)
          .orShould()
          .beMetaAnnotatedWith(Async.class)
          .because("주기·비동기 일은 공용 스케줄러·실행기가 아니라 그 일을 가진 빈의 스레드에서 돈다")
          .allowEmptyShould(true);

  // 클래스에 단 @Async는 그 클래스의 모든 공개 메서드를 비동기로 돌린다. 켜는 스위치 둘도 함께 막는다.
  static final ArchRule NO_ASYNC_CLASSES_OR_SWITCHES =
      noClasses()
          .should()
          .beMetaAnnotatedWith(Async.class)
          .orShould()
          .beMetaAnnotatedWith(EnableScheduling.class)
          .orShould()
          .beMetaAnnotatedWith(EnableAsync.class)
          .because("주기·비동기 일은 공용 스케줄러·실행기가 아니라 그 일을 가진 빈의 스레드에서 돈다")
          .allowEmptyShould(true);

  // 실행기를 구현한 컴포넌트는 @Bean 메서드 없이도 그 자체로 실행기 빈이 된다.
  static final ArchRule NO_EXECUTOR_COMPONENTS =
      noClasses()
          .that()
          .areMetaAnnotatedWith(Component.class)
          .should()
          .beAssignableTo(Executor.class)
          .orShould()
          .beAssignableTo(TaskScheduler.class)
          .because("실행기 빈을 두면 Boot 기본 작업 실행기가 물러난다")
          .allowEmptyShould(true);

  static final ArchRule NO_EXECUTOR_BEANS =
      methods()
          .that()
          .areAnnotatedWith(Bean.class)
          .should(NOT_RETURN_EXECUTOR_OR_SCHEDULER)
          .because("실행기 빈을 두면 Boot 기본 작업 실행기가 물러난다")
          .allowEmptyShould(true);

  @Test
  @DisplayName("스택 규칙 — @Scheduled·@Schedules·@Async 메서드가 없다")
  void noScheduledOrAsyncMethods() {
    NO_SCHEDULED_OR_ASYNC_METHODS.check(classesUnderTest);
  }

  @Test
  @DisplayName("스택 규칙 — 클래스에 단 @Async, @EnableScheduling·@EnableAsync가 없다")
  void noAsyncClassesOrSwitches() {
    NO_ASYNC_CLASSES_OR_SWITCHES.check(classesUnderTest);
  }

  @Test
  @DisplayName("스택 규칙 — 실행기·스케줄러를 구현한 컴포넌트가 없다")
  void noExecutorComponents() {
    NO_EXECUTOR_COMPONENTS.check(classesUnderTest);
  }

  @Test
  @DisplayName("스택 규칙 — 실행기·스케줄러를 돌려주는 @Bean이 없다")
  void noExecutorBeans() {
    NO_EXECUTOR_BEANS.check(classesUnderTest);
  }

  @Test
  @DisplayName("스택 규칙은 반증 표본을 잡는다 — 메서드·클래스의 주기·비동기 표시, 켜는 스위치, 실행기 @Bean·컴포넌트")
  void stackRulesCatchSamples() {
    JavaClasses samples =
        new ClassFileImporter()
            .importClasses(
                ScheduledSample.class,
                DoubleScheduledSample.class,
                AsyncSample.class,
                AsyncClassSample.class,
                SwitchSample.class,
                ExecutorBeanSample.class,
                ExecutorComponentSample.class,
                SchedulerComponentSample.class);

    assertThatThrownBy(() -> NO_SCHEDULED_OR_ASYNC_METHODS.check(samples))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("ScheduledSample.tick")
        .hasMessageContaining("DoubleScheduledSample.tick")
        .hasMessageContaining("AsyncSample.work");
    assertThatThrownBy(() -> NO_ASYNC_CLASSES_OR_SWITCHES.check(samples))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("AsyncClassSample")
        .hasMessageContaining("SwitchSample");
    assertThatThrownBy(() -> NO_EXECUTOR_COMPONENTS.check(samples))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("ExecutorComponentSample")
        .hasMessageContaining("SchedulerComponentSample")
        .hasMessageNotContaining("ExecutorBeanSample");
    assertThatThrownBy(() -> NO_EXECUTOR_BEANS.check(samples))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("ExecutorBeanSample.executor")
        .hasMessageContaining("ExecutorBeanSample.scheduler")
        .hasMessageContaining("ExecutorBeanSample.taskExecutor")
        .hasMessageContaining("ExecutorBeanSample.pool")
        .hasMessageNotContaining("ExecutorBeanSample.clock");
  }

  /** 반증 표본 — 주기 메서드. */
  static class ScheduledSample {
    @Scheduled(fixedDelay = 1_000)
    void tick() {}
  }

  /** 반증 표본 — 한 메서드에 두 번 단 주기 표시(컴파일되면 @Schedules). */
  static class DoubleScheduledSample {
    @Scheduled(fixedDelay = 1_000)
    @Scheduled(cron = "0 0 * * * *")
    void tick() {}
  }

  /** 반증 표본 — 클래스에 단 비동기 표시. */
  @Async
  static class AsyncClassSample {
    public void work() {}
  }

  /** 반증 표본 — 주기·비동기를 켜는 스위치. */
  @EnableScheduling
  @EnableAsync
  static class SwitchSample {}

  /** 반증 표본 — 실행기를 구현한 컴포넌트(@Service는 @Component를 메타로 단다). */
  @Service
  static class ExecutorComponentSample implements Executor {
    @Override
    public void execute(Runnable command) {
      command.run();
    }
  }

  /** 반증 표본 — 스케줄러를 상속한 컴포넌트. */
  @Component
  static class SchedulerComponentSample extends ThreadPoolTaskScheduler {}

  /** 반증 표본 — 비동기 메서드. */
  static class AsyncSample {
    @Async
    void work() {}
  }

  /** 반증 표본 — 실행기·스케줄러와 그 하위 타입을 돌려주는 빈, 그리고 걸리면 안 되는 보통 빈. */
  static class ExecutorBeanSample {
    @Bean
    Executor executor() {
      return Runnable::run;
    }

    @Bean
    ThreadPoolTaskScheduler scheduler() {
      return new ThreadPoolTaskScheduler();
    }

    @Bean
    TaskExecutor taskExecutor() {
      return Runnable::run;
    }

    @Bean
    ScheduledExecutorService pool() {
      return Executors.newSingleThreadScheduledExecutor();
    }

    @Bean
    Clock clock() {
      return Clock.systemUTC();
    }
  }

  // 이 헬퍼는 실물이 없는 구획(controller.internal)에도 쓰이므로 완화를 남긴다. 그 구획에 첫 클래스가 들어오면 대상이 생긴다.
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

  /**
   * 접미 후보 중 하나로 끝나는가. {@code orShould}와 {@code andShould}를 한 룰에 섞으면 결합 순서를 읽는 사람이 따져야 해서 "둘 중 하나"는
   * 조건 하나로 묶는다.
   */
  private static ArchCondition<JavaClass> haveSimpleNameEndingWithEither(String... suffixes) {
    return new ArchCondition<>(
        "have simple name ending with one of " + String.join(", ", suffixes)) {
      @Override
      public void check(JavaClass item, ConditionEvents events) {
        for (String suffix : suffixes) {
          if (item.getSimpleName().endsWith(suffix)) {
            return;
          }
        }
        events.add(
            SimpleConditionEvent.violated(
                item,
                "%s 의 이름이 %s 로 끝나지 않는다".formatted(item.getName(), String.join("·", suffixes))));
      }
    };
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
