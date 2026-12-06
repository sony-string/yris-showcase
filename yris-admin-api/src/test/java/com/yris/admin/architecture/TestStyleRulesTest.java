package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 테스트 스타일 룰 — assert 진입점 단일화 (backend/conventions.md 유닛 테스트 규약).
 *
 * <p>구조 룰({@link ArchitectureRulesTest})과 파일을 나눈 것은 근거가 다르기 때문이다: 저기는 backend-module.md §3의 레이어
 * 규범이고, 여기는 테스트 자신의 작성 규약이다. 대상도 다르다 — 구조 룰은 프로덕션 코드를, 이 룰은 두 테스트 소스셋을 본다({@link TestClasses}).
 *
 * <p>단언 라이브러리를 섞으면 실패 메시지 형식이 갈리고, 같은 검증을 두 어휘로 쓰게 되어 리뷰가 매번 "어느 쪽이 이 레포의 방식인가"를 다시 판단해야 한다.
 */
class TestStyleRulesTest {

  @Test
  @DisplayName("assert 진입점은 AssertJ 하나다 — JUnit Assertions를 쓰지 않는다")
  void noJupiterAssertions() {
    ArchRule rule =
        noClasses()
            .should()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.junit.jupiter.api.Assertions")
            .as("assert 진입점은 AssertJ assertThat 하나다");

    rule.check(TestClasses.importAll());
  }

  @Test
  @DisplayName("Hamcrest assert 진입점을 쓰지 않는다")
  void noHamcrestMatcherAssert() {
    // org.hamcrest.Matchers(matcher 자체)는 금지하지 않는다 — MockMvc가 matcher를 인자로 받는 자리를 막지 않기 위한 경계.
    ArchRule rule =
        noClasses()
            .should()
            .dependOnClassesThat()
            .haveFullyQualifiedName("org.hamcrest.MatcherAssert")
            .as("금지 대상은 assert 진입점뿐이다");

    rule.check(TestClasses.importAll());
  }
}
