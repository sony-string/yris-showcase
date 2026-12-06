package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.yris.admin.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Spring 컨텍스트를 띄우는 테스트는 반드시 Testcontainers PostgreSQL을 받아야 한다.
 *
 * <p>임베디드 DB를 클래스패스에서 뺐으므로 컨테이너를 못 받은 테스트는 부팅 실패로 드러난다. 이 룰은 그 실패를 <strong>테스트 실행 전으로 앞당긴다</strong>
 * — 원인이 "@Import를 빠뜨렸다"임을 실패 메시지가 직접 말해주므로 스택트레이스를 해석할 필요가 없다.
 *
 * <p>{@link com.yris.admin.testsupport.PostgresDataJpaTest}·{@link
 * com.yris.admin.testsupport.PostgresSpringBootTest} 메타 애노테이션을 쓰면 자동으로 만족한다.
 */
class TestcontainersEnforcementTest {

  /** 컨텍스트를 띄우면서 datasource를 요구하는 테스트 애노테이션. */
  private static final List<String> CONTEXT_TEST_ANNOTATIONS =
      List.of(
          "org.springframework.boot.test.context.SpringBootTest",
          "org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest",
          "org.springframework.boot.jdbc.test.autoconfigure.JdbcTest");

  private static final String IMPORT_ANNOTATION = "org.springframework.context.annotation.Import";

  @Test
  @DisplayName("컨텍스트를 띄우는 테스트는 TestcontainersConfiguration을 받아야 한다")
  void contextTestsMustImportTestcontainers() {
    classes()
        .that(new DescribedPredicateOfContextTest())
        .should(IMPORT_TESTCONTAINERS)
        .allowEmptyShould(true)
        .check(TestClasses.importAll());
  }

  @Test
  @DisplayName("공용 컨테이너는 빈이 아니다 — 컨텍스트 하나가 닫혀도 JVM 공용 컨테이너가 멈추지 않는다")
  void sharedContainersAreNotBeans() {
    // 클래스 리터럴·리플렉션은 정적 초기화를 돌리지 않으므로 컨테이너가 뜨지 않는다.
    List<String> containerBeans =
        java.util.Arrays.stream(TestcontainersConfiguration.class.getDeclaredMethods())
            .filter(
                method ->
                    method.isAnnotationPresent(org.springframework.context.annotation.Bean.class))
            .filter(
                method ->
                    org.testcontainers.lifecycle.Startable.class.isAssignableFrom(
                        method.getReturnType()))
            .map(java.lang.reflect.Method::getName)
            .toList();
    org.assertj.core.api.Assertions.assertThat(containerBeans).isEmpty();
  }

  private static final class DescribedPredicateOfContextTest
      extends com.tngtech.archunit.base.DescribedPredicate<JavaClass> {

    DescribedPredicateOfContextTest() {
      super("@SpringBootTest·@DataJpaTest·@JdbcTest가 (메타) 부착된 테스트");
    }

    @Override
    public boolean test(JavaClass javaClass) {
      return annotationsOf(javaClass).stream()
          .anyMatch(name -> CONTEXT_TEST_ANNOTATIONS.contains(name));
    }
  }

  private static final ArchCondition<JavaClass> IMPORT_TESTCONTAINERS =
      new ArchCondition<>(
          "TestcontainersConfiguration을 @Import 해야 한다"
              + "(@PostgresDataJpaTest·@PostgresSpringBootTest를 쓰면 자동 충족)") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          if (importsTestcontainers(item)) {
            return;
          }
          String message =
              ("%s 는 Spring 컨텍스트를 띄우지만 TestcontainersConfiguration을 받지 않는다. "
                      + "@PostgresDataJpaTest / @PostgresSpringBootTest 로 바꾸거나 "
                      + "@Import(TestcontainersConfiguration.class)를 붙여라 — "
                      + "임베디드 DB가 없으므로 이대로면 부팅 단계에서 깨진다.")
                  .formatted(item.getName());
          events.add(SimpleConditionEvent.violated(item, message));
        }
      };

  /**
   * 클래스에 붙은 애노테이션 타입명 — 직접 부착분 + 메타 애노테이션을 <strong>깊이 제한 없이</strong> 전개한다.
   *
   * <p>1단계만 펴면 {@code @PostgresSpringBootTest}를 다시 감싼 애노테이션(도메인별 축약 등)이 탐지와 검사 양쪽에서 빠진다. Spring은 메타
   * 체인 전체를 보므로 런타임은 멀쩡하고 룰만 눈이 머는데, 그 "조용한 대상 밖"이 이 룰셋이 없애려는 실패 모드다. 애노테이션은 서로를 참조할 수 있어(예:
   * {@code @Documented}) visited 집합으로 사이클을 끊는다.
   */
  private static List<String> annotationsOf(JavaClass javaClass) {
    List<String> names = new ArrayList<>();
    walkAnnotations(
        javaClass, new HashSet<>(), annotation -> names.add(annotation.getRawType().getName()));
    return names;
  }

  /** 직접 부착됐든 메타 체인 어디에 있든 {@code @Import}가 TestcontainersConfiguration을 담는지. */
  private static boolean importsTestcontainers(JavaClass javaClass) {
    boolean[] found = {false};
    walkAnnotations(
        javaClass,
        new HashSet<>(),
        annotation -> found[0] = found[0] || declaresTestcontainers(annotation));
    return found[0];
  }

  /**
   * 애노테이션 체인을 깊이 우선으로 훑는다. {@code java.lang.annotation} 메타 애노테이션은 들어가지 않는다.
   *
   * <p>사이클 차단은 <strong>훑은 소유 타입</strong> 기준이다. 애노테이션 타입 기준으로 막으면 같은 타입이 다른 값으로 두 번 나올 때(예: 서로 다른
   * {@code @Import}) 두 번째가 통째로 건너뛰어져, 정작 찾는 값이 그쪽에 있으면 룰이 조용히 틀린 답을 낸다.
   */
  private static void walkAnnotations(
      JavaClass owner, Set<String> visitedOwners, Consumer<JavaAnnotation<JavaClass>> visitor) {
    if (!visitedOwners.add(owner.getName())) {
      return;
    }
    for (JavaAnnotation<JavaClass> annotation : owner.getAnnotations()) {
      JavaClass type = annotation.getRawType();
      if (type.getPackageName().startsWith("java.lang.annotation")) {
        continue;
      }
      visitor.accept(annotation);
      walkAnnotations(type, visitedOwners, visitor);
    }
  }

  private static boolean declaresTestcontainers(JavaAnnotation<JavaClass> annotation) {
    if (!annotation.getRawType().getName().equals(IMPORT_ANNOTATION)) {
      return false;
    }
    Optional<Object> value = annotation.get("value");
    if (value.isEmpty() || !(value.get() instanceof Object[] imported)) {
      return false;
    }
    for (Object candidate : imported) {
      if (candidate instanceof JavaClass importedClass
          && importedClass.getName().equals(TestcontainersConfiguration.class.getName())) {
        return true;
      }
    }
    return false;
  }
}
