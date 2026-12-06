package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.yris.admin.common.exception.ErrorCode;
import jakarta.persistence.Entity;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 같이보기 시계 봇 도메인에 봇 표·예약 작업이 없다(SPEC-FDH-307-admin-be 케이스 130 · LD-3·LD-27). 옛 「로그인 값 넣기」 경로와 봇 계정
 * 적기의 타입·슬러그도 없다(SPEC-FDH-336-admin-be 케이스 71 · LD-8 · SD-16).
 *
 * <p>봇 설정·상태·기록은 봇 서버 감독 메모리에만 있고 admin-api 는 조회 프록시다. 이 도메인에 엔티티·저장소·예약 작업이 생기면 그 설계가 조용히 되살아난
 * 것이다.
 */
class CowatchBotStructureTest {

  private static final String DOMAIN = MainClasses.BASE_PACKAGE + ".cowatchbot..";

  private static JavaClasses classesUnderTest;

  @BeforeAll
  static void importMainClasses() {
    classesUnderTest = MainClasses.importAll();
  }

  @Test
  @DisplayName("케이스 130 — cowatchbot 에 @Entity·Repository 타입이 없다")
  void noEntitiesOrRepositories() {
    noClasses()
        .that()
        .resideInAPackage(DOMAIN)
        .should()
        .beAnnotatedWith(Entity.class)
        .orShould()
        .beAssignableTo(Repository.class)
        .check(classesUnderTest);
  }

  @Test
  @DisplayName("케이스 130 — cowatchbot 에 @Scheduled 메서드가 없다")
  void noScheduledJobs() {
    noMethods()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage(DOMAIN)
        .should()
        .beAnnotatedWith(Scheduled.class)
        .check(classesUnderTest);
  }

  @Test
  @DisplayName("케이스 130 — cowatchbot.entity·cowatchbot.repository 패키지가 없다")
  void noEntityOrRepositoryPackages() {
    noClasses()
        .should()
        .resideInAnyPackage(
            MainClasses.BASE_PACKAGE + ".cowatchbot.entity..",
            MainClasses.BASE_PACKAGE + ".cowatchbot.repository..")
        .check(classesUnderTest);
  }

  @Test
  @DisplayName(
      "FDH-341 케이스 71 — 옛 로그인 값 경로·봇 계정 적기 타입 6종이 main 에 없다(RefreshTokenPeek·CoreAuthClient·…·BotAccountRepository)")
  void legacyLoginTypesAreGone() {
    List<String> removed =
        List.of(
            "RefreshTokenPeek",
            "CoreAuthClient",
            "HttpCoreAuthClient",
            "RefreshOutcome",
            "BotAccount",
            "BotAccountRepository");

    assertThat(classesUnderTest.stream().map(JavaClass::getSimpleName))
        .doesNotContainAnyElementsOf(removed);
  }

  @Test
  @DisplayName(
      "FDH-341 케이스 71 — 슬러그 cowatch-bot-login-rejected·reconsent-required·account-mismatch 가 ErrorCode 에 없다")
  void legacyLoginSlugsAreGone() {
    assertThat(Arrays.stream(ErrorCode.values()).map(ErrorCode::getSlug))
        .doesNotContain(
            "cowatch-bot-login-rejected",
            "cowatch-bot-reconsent-required",
            "cowatch-bot-account-mismatch");
  }
}
