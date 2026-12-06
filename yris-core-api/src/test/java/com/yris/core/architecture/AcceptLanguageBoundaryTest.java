package com.yris.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.yris.core.auth.dto.interdomain.command.SignupCommand;
import com.yris.core.common.Language;
import com.yris.core.common.web.AcceptLanguages;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code Accept-Language}는 웹 경계에서만 읽는다.
 *
 * <p>헤더가 서비스까지 내려가면 같은 헤더를 두 곳에서 각자 해석하게 되고, 그 갈림은 예외가 아니라 <b>사용자마다 다른 기본값</b>으로만 드러난다. 그래서 파서의 도달
 * 범위와 서비스가 받는 타입을 함께 못 박는다.
 */
class AcceptLanguageBoundaryTest {

  private static final JavaClasses CLASSES = MainClasses.importAll();

  @Test
  @DisplayName("헤더 파서는 컨트롤러와 자기 패키지 밖에서 쓰이지 않는다")
  void parserStaysAtTheWebBoundary() {
    noClasses()
        .that()
        .resideOutsideOfPackages("..controller..", "com.yris.core.common.web..")
        .should()
        .dependOnClassesThat()
        .belongToAnyOf(AcceptLanguages.class)
        .as("Accept-Language 해석은 웹 경계의 일이다")
        .check(CLASSES);
  }

  @Test
  @DisplayName("언어 범위 파싱 API도 컨트롤러와 자기 패키지 밖에서 쓰이지 않는다")
  void languageRangeParsingStaysAtTheWebBoundary() {
    // 파서를 우회해 직접 파싱하면 같은 규칙이 두 벌이 된다 — 공용 파서를 둔 이유가 사라진다.
    noClasses()
        .that()
        .resideOutsideOfPackages("..controller..", "com.yris.core.common.web..")
        .should()
        .dependOnClassesThat()
        .belongToAnyOf(Locale.LanguageRange.class)
        .check(CLASSES);
  }

  @Test
  @DisplayName("서비스가 받는 계약에는 헤더 문자열이 아니라 해석값이 실린다")
  void servicesReceiveResolvedValues() {
    assertThat(componentTypeOf(SignupCommand.Profile.class, "nicknameLanguage"))
        .isEqualTo(Language.class);
  }

  private static Class<?> componentTypeOf(Class<?> contract, String name) {
    return Arrays.stream(contract.getRecordComponents())
        .filter(component -> component.getName().equals(name))
        .findFirst()
        .map(RecordComponent::getType)
        .orElseThrow(
            () -> new AssertionError("%s에 %s 컴포넌트가 없다".formatted(contract.getSimpleName(), name)));
  }
}
