package com.yris.core.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.yris.archfixture.naming.controller.external.BarInternalController;
import com.yris.archfixture.naming.controller.internal.InternalFooController;
import com.yris.archfixture.naming.controller.internals.BazInternalController;
import com.yris.archfixture.naming.dto.api.external.response.BarInternalResponse;
import com.yris.archfixture.naming.dto.api.internal.response.FooResponse;
import com.yris.archfixture.naming.dto.api.internal.response.InternalFooResponse;
import com.yris.core.inquiry.controller.external.HoneypotResponseAdvice;
import com.yris.core.inquiry.controller.external.InquirySubmissionReader;
import com.yris.core.users.controller.internal.UserProfileInternalController;
import com.yris.core.users.dto.api.internal.response.UserProfilesInternalResponse;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 내부/외부 명명 룰이 위반을 실제로 잡는지 — 초록인 룰이 아무것도 검사하지 않는 상태를 막는다.
 *
 * <p>위반 표본은 {@code com.yris.core} 스캔 밖({@code com.yris.archfixture})에 두고 따로 임포트한다. 구조 룰의 본 검사 대상에
 * 섞이면 본 검사가 깨지기 때문이다. 실패 메시지에 표본 이름이 들어 있는지까지 본다 — 대상이 비어서 난 실패와 가르기 위해서다.
 *
 * <p>검사하는 룰 객체는 {@link ArchitectureRulesTest}의 팩터리가 만든 것 그대로다.
 */
class NamingRuleCounterExampleTest {

  /** 외부 요청 구획의 본문 정규화 값 타입 — 요청·응답이 아닌 타입이 외부 구획에 있다는 표본이다. */
  private static final String SUBMISSION_TEXT =
      "com.yris.core.inquiry.dto.api.external.request.SubmissionText";

  private static JavaClasses fixtures;
  private static JavaClasses mainClasses;

  @BeforeAll
  static void importClasses() {
    fixtures = new ClassFileImporter().importPackages("com.yris.archfixture.naming");
    mainClasses = MainClasses.importAll();
  }

  @Nested
  @DisplayName("컨트롤러 명명")
  class ControllerNaming {

    @Test
    @DisplayName("내부 구획의 접두형 컨트롤러 이름을 잡는다")
    void rejectsPrefixedInternalController() {
      assertViolates(ArchitectureRulesTest.internalControllerNaming(), InternalFooController.class);
    }

    @Test
    @DisplayName("외부 구획의 내부 컨트롤러 접미를 잡는다")
    void rejectsInternalSuffixInExternal() {
      assertViolates(ArchitectureRulesTest.externalControllerNaming(), BarInternalController.class);
    }

    @Test
    @DisplayName("내부 구획과 이름만 닮은 이웃 패키지의 내부 컨트롤러 접미를 잡는다")
    void rejectsInternalSuffixInNeighbourPackage() {
      assertViolates(ArchitectureRulesTest.externalControllerNaming(), BazInternalController.class);
    }

    @Test
    @DisplayName("접미형 내부 컨트롤러와 외부 구획의 보조 클래스는 통과한다")
    void acceptsSuffixedControllerAndExternalHelpers() {
      assertPasses(
          ArchitectureRulesTest.internalControllerNaming(), UserProfileInternalController.class);
      assertPasses(
          ArchitectureRulesTest.externalControllerNaming(),
          HoneypotResponseAdvice.class,
          InquirySubmissionReader.class);
    }
  }

  @Nested
  @DisplayName("API DTO 명명")
  class ApiDtoNaming {

    @Test
    @DisplayName("내부 구획의 접두형 이름과 외부식 이름을 모두 잡는다")
    void rejectsPrefixedAndExternalStyleNamesInInternal() {
      assertViolates(
          ArchitectureRulesTest.internalApiDtoNaming(),
          InternalFooResponse.class,
          FooResponse.class);
    }

    @Test
    @DisplayName("외부 구획의 내부 응답 접미를 잡는다")
    void rejectsInternalSuffixInExternal() {
      assertViolates(ArchitectureRulesTest.externalApiDtoNaming(), BarInternalResponse.class);
    }

    @Test
    @DisplayName("접미형 내부 응답과 외부 구획의 값 타입은 통과한다")
    void acceptsSuffixedResponseAndExternalValueTypes() {
      assertPasses(
          ArchitectureRulesTest.internalApiDtoNaming(), UserProfilesInternalResponse.class);
      // 패키지 가시 타입이라 이름으로 짚는다.
      assertPasses(ArchitectureRulesTest.externalApiDtoNaming(), SUBMISSION_TEXT);
    }
  }

  private static void assertViolates(ArchRule rule, Class<?>... samples) {
    assertThatThrownBy(() -> rule.check(fixtures))
        .isInstanceOf(AssertionError.class)
        .satisfies(
            error -> {
              for (Class<?> sample : samples) {
                assertThat(error.getMessage()).contains(sample.getName());
              }
            });
  }

  /** 통과 대상이 검사 집합에 실제로 있어야 「통과」가 공허하지 않다. */
  private static void assertPasses(ArchRule rule, Class<?>... expectedMembers) {
    assertPasses(rule, Arrays.stream(expectedMembers).map(Class::getName).toArray(String[]::new));
  }

  private static void assertPasses(ArchRule rule, String... expectedMembers) {
    for (String member : expectedMembers) {
      assertThat(mainClasses.contain(member)).as(member).isTrue();
    }
    assertThatCode(() -> rule.check(mainClasses)).doesNotThrowAnyException();
  }
}
