package com.yris.cowatch.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.yris.cowatch.common.event.LocalControlPublisher;
import com.yris.cowatch.common.event.LocalRoomEventBus;
import com.yris.cowatch.common.event.rabbit.RabbitControlPublisher;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.event.rabbit.RabbitRoomEventBus;
import com.yris.cowatch.common.realtime.LocalRoomBinding;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 대체 구현 빈이 운영(qa·prod) 프로파일에 뜨지 않는지 컨텍스트 없이 본다.
 *
 * <p>대체 구현은 두 부류다. 조작 입구·고정 데이터·임시 연결처럼 {@code stub}에서만 뜨는 것, 그리고 기본 프로파일의 대체 기본 빈이 {@code stub}의
 * 임시 빈과 같은 계약을 두고 겹치는 자리에서 {@code !stub}으로 비켜 선 것이다. 후자는 {@code stub}에 같은 계약의 짝이 있어야 한다 — 없으면
 * {@code stub} 프로파일에서 그 계약의 빈이 비어 기동하지 못한다.
 *
 * <p>짝을 요구하는 것은 우리 계약(이 코드가 정의한 인터페이스)을 구현한 {@code !stub} 빈뿐이다. 계약을 구현하지 않는 {@code !stub} 빈 — 실제
 * 구현에만 딸린 기반(브로커 자원 설정·연결 상태·소비 리스너 등) — 은 {@code stub}에서 아무도 찾지 않으므로 짝이 필요 없다.
 *
 * <p>동기화 상태의 고정 구현은 프로파일과 무관한 기본 빈이라 예외다. 동기화 상태 구현이 들어오면 그 PR이 걷는다. 작품 목록의 고정 구현은 {@code stub}
 * 전용이고, 기본 프로파일의 작품 목록은 실제 구현이다.
 */
class StubProfileRulesTest {

  private static final JavaClasses CLASSES = MainClasses.importAll();

  /** 프로파일과 무관하게 뜨는 대체 기본 빈. */
  private static final Set<String> PROFILE_AGNOSTIC = Set.of();

  private static final DescribedPredicate<JavaClass> SPRING_BEANS =
      new DescribedPredicate<>("are Spring components") {
        @Override
        public boolean test(JavaClass item) {
          return item.isAnnotatedWith(Component.class) || item.isMetaAnnotatedWith(Component.class);
        }
      };

  private static final DescribedPredicate<JavaClass> SUBSTITUTES =
      new DescribedPredicate<>("are substitute implementations") {
        @Override
        public boolean test(JavaClass item) {
          String name = item.getSimpleName();
          return item.getPackageName().contains(".stub")
              || item.getPackageName().contains(".interimroom")
              || name.contains("Stub")
              || name.contains("Fixture");
        }
      };

  @Test
  @DisplayName("대체 구현 빈은 stub 프로파일 전용이거나, 기본 빈이면 !stub으로 비켜 선다")
  void substitutesAreProfileScoped() {
    classes()
        .that(SPRING_BEANS)
        .and(SUBSTITUTES)
        .and(
            DescribedPredicate.not(
                DescribedPredicate.describe(
                    "are profile-agnostic defaults", c -> PROFILE_AGNOSTIC.contains(c.getName()))))
        .should(HAVE_STUB_OR_NOT_STUB_PROFILE)
        .check(CLASSES);
  }

  @Test
  @DisplayName("우리 계약을 구현한 !stub 빈마다 stub 프로파일에 같은 계약의 짝이 있다")
  void everyNotStubBeanHasStubPair() {
    List<JavaClass> stubBeans =
        CLASSES.stream().filter(SPRING_BEANS).filter(c -> profileOf(c).contains("stub")).toList();

    classes()
        .that(SPRING_BEANS)
        .and(DescribedPredicate.describe("are !stub beans", c -> profileOf(c).contains("!stub")))
        .and(
            DescribedPredicate.describe(
                "implement a contract of ours", c -> !contractsOf(c).isEmpty()))
        .should(haveStubPairAmong(stubBeans))
        .check(CLASSES);
  }

  @Test
  @DisplayName("브리지의 계약 구현 셋은 !stub이고, 같은 계약의 로컬 구현 셋은 stub이다")
  void bridgePortsArePairedWithLocalImplementations() {
    assertThat(profileOf(CLASSES.get(RabbitRoomEventBus.class))).containsExactly("!stub");
    assertThat(profileOf(CLASSES.get(RabbitControlPublisher.class))).containsExactly("!stub");
    assertThat(profileOf(CLASSES.get(RabbitRoomBinding.class))).containsExactly("!stub");
    assertThat(profileOf(CLASSES.get(LocalRoomEventBus.class))).containsExactly("stub");
    assertThat(profileOf(CLASSES.get(LocalControlPublisher.class))).containsExactly("stub");
    assertThat(profileOf(CLASSES.get(LocalRoomBinding.class))).containsExactly("stub");
  }

  @Test
  @DisplayName("프로파일과 무관한 대체 기본 빈은 동기화 상태 하나뿐이다")
  void onlySyncStateIsProfileAgnostic() {
    List<String> agnostic =
        CLASSES.stream()
            .filter(SPRING_BEANS)
            .filter(SUBSTITUTES)
            .filter(c -> profileOf(c).isEmpty())
            .map(JavaClass::getName)
            .toList();

    assertThat(agnostic).containsExactlyInAnyOrderElementsOf(PROFILE_AGNOSTIC);
  }

  private static final ArchCondition<JavaClass> HAVE_STUB_OR_NOT_STUB_PROFILE =
      new ArchCondition<>("be annotated with @Profile(\"stub\") or @Profile(\"!stub\")") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          List<String> profiles = profileOf(item);
          if (!profiles.equals(List.of("stub")) && !profiles.equals(List.of("!stub"))) {
            events.add(
                SimpleConditionEvent.violated(
                    item, "%s 의 @Profile이 %s 다".formatted(item.getName(), profiles)));
          }
        }
      };

  private static ArchCondition<JavaClass> haveStubPairAmong(List<JavaClass> stubBeans) {
    return new ArchCondition<>("have a stub bean implementing the same contract") {
      @Override
      public void check(JavaClass item, ConditionEvents events) {
        Set<String> contracts = contractsOf(item);
        boolean paired =
            stubBeans.stream().anyMatch(stub -> !disjoint(contracts, contractsOf(stub)));
        if (!paired) {
          events.add(
              SimpleConditionEvent.violated(
                  item, "%s 의 계약 %s 을 구현한 stub 빈이 없다".formatted(item.getName(), contracts)));
        }
      }
    };
  }

  /** 우리 코드가 정의한 인터페이스 중 이 클래스가 구현하는 것. */
  private static Set<String> contractsOf(JavaClass item) {
    return item.getAllRawInterfaces().stream()
        .map(JavaClass::getName)
        .filter(name -> name.startsWith(MainClasses.BASE_PACKAGE + "."))
        .collect(Collectors.toSet());
  }

  private static boolean disjoint(Set<String> left, Set<String> right) {
    return left.stream().noneMatch(right::contains);
  }

  private static List<String> profileOf(JavaClass item) {
    return Optional.ofNullable(item.reflect().getAnnotation(Profile.class))
        .map(profile -> Arrays.asList(profile.value()))
        .orElse(List.of());
  }
}
