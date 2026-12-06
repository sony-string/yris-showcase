package com.yris.admin.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code contract} 스키마에 매핑된 {@code @Entity}는 {@code @Immutable}이어야 한다.
 *
 * <p>{@code cross-database.md} §9가 <em>"{@code contract} 뷰 엔티티가 생기면 룰이 한 종 는다"</em>로 예고한 룰이며, 이
 * 스토리가 그 첫 뷰 엔티티를 만들면서 함께 들어온다.
 *
 * <p><strong>왜 룰이 필요한가</strong>: 빠뜨려도 <strong>조용히 통과한다</strong>. 매핑은 성립하고 조회도 되며, Hibernate가 더티
 * 체킹으로 뷰에 UPDATE를 시도하는 순간에야 문제가 드러난다 — 어드민에는 뷰 쓰기 권한이 없으므로 그 시점은 <em>런타임 권한 오류</em>다. 그 실패를 빌드 시점으로
 * 앞당기는 것이 이 룰의 값이다.
 *
 * <p>같은 파일에서 <strong>판정 자체가 살아 있는지</strong>도 함께 본다. 대상이 전부 제자리에 있으면 룰은 통과하는데, 그 통과는 술어가 망가져 아무것도 못
 * 잡는 상태와 구분되지 않는다({@code TransactionManagerNamingTest}가 픽스처로 같은 공백을 메우는 것과 같은 이유다).
 */
class ContractEntityRulesTest {

  @Test
  @DisplayName("룰 — contract 스키마 매핑 엔티티는 @Immutable 필수")
  void contractEntitiesAreImmutable() {
    classes()
        .that()
        .areAnnotatedWith(Entity.class)
        .and(MAP_TO_CONTRACT_SCHEMA)
        .should(BE_IMMUTABLE)
        .allowEmptyShould(false)
        .check(MainClasses.importAll());
  }

  @Test
  @DisplayName("판정이 contract 매핑과 그 밖을 가른다(자체 검증)")
  void predicateDistinguishesContractSchema() {
    org.assertj.core.api.Assertions.assertThat(
            MainClasses.importAll().stream()
                .filter(clazz -> clazz.isAnnotatedWith(Entity.class))
                .filter(MAP_TO_CONTRACT_SCHEMA::test)
                .map(JavaClass::getSimpleName)
                .sorted()
                .toList())
        .as("contract 매핑 엔티티를 실제로 골라내는가 — 0건이면 룰이 공허하게 통과한다")
        .containsExactly(
            "AdminActivityView",
            "AnimeJobProgressView",
            "AnimeMetaView",
            "AnimeSeasonAxisView",
            "CharacterCastView",
            "CharacterIdentityView",
            "DeltaFieldRuleView",
            "EnrichmentQueueView",
            "EpisodePlotBasisView",
            "GlossaryManualTermView",
            "GlossaryView",
            "JobStatusView",
            "OnboardingRegistrationView",
            "PromotionQueueView",
            "ReviewCardTargetView",
            "ReviewQueueView",
            "SongLinkView",
            "SongReviewQueueView",
            "SourceMappingView",
            "SubtitleAbsenceQueueView",
            "SubtitleMappingView",
            "ViewTransitionView",
            "ViewVersionsView");

    org.assertj.core.api.Assertions.assertThat(
            MainClasses.importAll().stream()
                .filter(clazz -> clazz.isAnnotatedWith(Entity.class))
                .filter(clazz -> !MAP_TO_CONTRACT_SCHEMA.test(clazz))
                .map(JavaClass::getSimpleName)
                .toList())
        .as("스키마를 지정하지 않은 엔티티는 대상 밖이어야 한다 — 아니면 룰이 자기 DB 엔티티까지 @Immutable로 몬다")
        .contains("AdminAccount", "Anime", "Translation");
  }

  /** {@code @Table(schema = "contract")}로 매핑된 클래스. */
  private static final com.tngtech.archunit.base.DescribedPredicate<JavaClass>
      MAP_TO_CONTRACT_SCHEMA =
          new com.tngtech.archunit.base.DescribedPredicate<>("contract 스키마에 매핑된다") {
            @Override
            public boolean test(JavaClass item) {
              return item.tryGetAnnotationOfType(Table.class)
                  .map(table -> "contract".equals(table.schema()))
                  .orElse(false);
            }
          };

  private static final ArchCondition<JavaClass> BE_IMMUTABLE =
      new ArchCondition<>("@org.hibernate.annotations.Immutable 이 붙어 있어야 한다") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          if (item.isAnnotatedWith(Immutable.class)) {
            return;
          }
          events.add(
              SimpleConditionEvent.violated(
                  item,
                  """
                  %s 는 contract 뷰에 매핑됐는데 @Immutable 이 없다. \
                  더티 체킹이 UPDATE를 시도하고, 어드민에 뷰 쓰기 권한이 없어 런타임 권한 오류로만 드러난다.\
                  """
                      .formatted(item.getName())));
        }
      };
}
