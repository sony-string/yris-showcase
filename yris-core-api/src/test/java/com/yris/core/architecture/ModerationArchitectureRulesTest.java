package com.yris.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code users.moderation}이 구조 룰 안에 남아 있는지 본다.
 *
 * <p>이 패키지는 <b>레이어 패키지가 아니다</b> — controller·service·repository·entity 어디에도 속하지 않는 순수 규칙 묶음이라 레이어
 * 의존 방향 룰({@link ArchitectureRulesTest} 룰 1)의 대상 밖이다. 대상 밖이라는 사실이 "아무 룰도 안 걸린다"로 읽히지 않게, 그래도 걸려야 하는
 * 두 가지를 여기서 이름 붙여 못 박는다: 트랜잭션 경계를 들고 오지 않을 것과, 다른 도메인에 손을 뻗지 않을 것이다.
 *
 * <p>룰 2·5의 정의는 {@link ArchitectureRulesTest}가 이미 전 클래스에 걸어 두었다 — 여기서 재서술하는 것이 아니라 이 패키지에 <b>대상이
 * 있다</b>는 것과 그 좁힌 형태를 함께 둔다.
 */
class ModerationArchitectureRulesTest {

  private static final String MODERATION = "com.yris.core.users.moderation..";

  private static final JavaClasses CLASSES = MainClasses.importAll();

  @Test
  @DisplayName("룰 2 — 판정 묶음은 @Transactional을 들고 오지 않는다")
  void moderationDeclaresNoTransaction() {
    // 트랜잭션 경계는 service 하나다. 판정은 DB를 만지지 않으므로 경계를 가질 이유도 없다.
    noClasses()
        .that()
        .resideInAPackage(MODERATION)
        .should()
        .beAnnotatedWith(Transactional.class)
        .check(CLASSES);
  }

  @Test
  @DisplayName("룰 5 — 판정 묶음은 자기 도메인 밖을 참조하지 않는다")
  void moderationStaysInsideItsDomain() {
    // 도메인 크로스 참조는 service만 할 수 있다. 여기서 다른 도메인을 읽기 시작하면
    // "순수 함수·상태 없음"이라는 전제가 조용히 사라진다.
    noClasses()
        .that()
        .resideInAPackage(MODERATION)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "com.yris.core.anime..",
            "com.yris.core.auth..",
            "com.yris.core.curation..",
            "com.yris.core.guide..",
            "com.yris.core.inquiry..",
            "com.yris.core.notify..",
            "com.yris.core.policy..",
            "com.yris.core.progress..")
        .check(CLASSES);
  }

  @Test
  @DisplayName("판정 묶음은 리포지토리·엔티티에 닿지 않는다")
  void moderationTouchesNoPersistence() {
    // 목록은 기동 시 올린 메모리 집합이다 — DB를 읽기 시작하면 요청마다 왕복이 생기고
    // 순수 함수라는 성질이 깨진다.
    noClasses()
        .that()
        .resideInAPackage(MODERATION)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("..repository..", "..entity..")
        .check(CLASSES);
  }

  @Test
  @DisplayName("판정 묶음에 검사 대상이 실재한다")
  void moderationPackageIsNotEmpty() {
    // 위 세 룰은 전부 금지 룰이라 대상이 0건이면 공허하게 통과한다.
    classes()
        .that()
        .resideInAPackage(MODERATION)
        .should()
        .resideInAPackage("com.yris.core.users..")
        .check(CLASSES);
  }
}
