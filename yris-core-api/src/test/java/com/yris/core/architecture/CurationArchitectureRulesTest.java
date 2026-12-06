package com.yris.core.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Column;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이 슬라이스가 얹는 <strong>큐레이션 전용 ArchUnit 6종</strong>.
 *
 * <p>구조 룰 8종은 {@link ArchitectureRulesTest}(be-setup/FDH-109 소유)가 이미 세웠다 — 여기서 그것을 재서술하거나 발명하지 않는다.
 * ①~④는 전부 <strong>번역 공통 테이블 + DB 트리거 GC</strong>라는 형태가 코드에 요구하는 제약이고, 그 네 항목은 데이터 모델 결정이 파급으로 지목해 둔
 * 것 그대로다: "ArchUnit 룰 추가 대상 — 번역 포인터 연관 매핑 금지 · 번역 엔티티에서 나가는 연관 금지 · 큐레이션 2차 캐시 금지 · 큐레이션 서비스의
 * {@code @Transactional} 매니저 명시 강제."
 *
 * <p>⑤·⑥은 <strong>시간 컬럼 규약</strong>(스토리 장부 SD-11)의 코드 쪽 절반이다 — DB 쪽 절반은 {@code
 * com.yris.core.schema.TimestampCatalogMetaTest}가 카탈로그를 대조해 진다.
 *
 * <p>대상 범위를 큐레이션 패키지로 좁히지 않고 {@code com.yris.core} 전체로 둔다 — 도메인 패키지 이름을 룰에 박으면 패키지를 옮기는 순간 룰이 조용히
 * 대상 0건이 된다. 현재 이 서비스의 도메인이 큐레이션뿐이라 실효 범위는 같다.
 */
class CurationArchitectureRulesTest {

  /** JPA 연관 어노테이션 — 클래스 리터럴 대신 이름으로 지목해 매핑 어노테이션 추가에 열어 둔다. */
  private static final List<String> ASSOCIATION_ANNOTATIONS =
      List.of(
          "jakarta.persistence.ManyToOne",
          "jakarta.persistence.OneToOne",
          "jakarta.persistence.OneToMany",
          "jakarta.persistence.ManyToMany",
          "jakarta.persistence.ElementCollection");

  private static JavaClasses classesUnderTest;

  @BeforeAll
  static void importMainClasses() {
    classesUnderTest = MainClasses.importAll();
  }

  /**
   * 룰 ① — 이름이 {@code ...TranslationId}인 필드는 반드시 스칼라 {@code Long}이고 JPA 연관 어노테이션이 붙지 않는다.
   *
   * <p>연관으로 매핑하는 순간 회수 주체가 <strong>둘</strong>이 된다: JPA의 cascade·orphanRemoval과 DB의 GC 트리거. 데이터 모델
   * 결정이 매핑 방식을 못박은 이유가 그것이다 — "번역 포인터를 연관이 아니라 스칼라 {@code Long}으로 매핑한다(연관 매핑을 두면
   * cascade/orphanRemoval이 트리거와 병존해 {@code StaleStateException}이 확정 발생한다).
   *
   * <p>타입 단언과 어노테이션 금지를 <strong>둘 다</strong> 두는 이유: 타입만 보면 {@code @ManyToOne}이 붙은 {@code Long}(잘못된
   * 매핑이지만 컴파일되는 형태)을 놓치고, 어노테이션만 보면 {@code Translation} 타입 필드를 무연관으로 선언한 경우를 놓친다.
   */
  @Test
  @DisplayName("번역 포인터 필드는 연관이 아니라 스칼라 Long이다")
  void translationPointerIsScalar() {
    fields()
        .that()
        .haveNameMatching(".*TranslationId")
        .should()
        .haveRawType(Long.class)
        .because("번역 포인터를 연관으로 매핑하면 cascade·orphanRemoval이 GC 트리거와 회수를 다툰다")
        .check(classesUnderTest);

    for (String annotation : ASSOCIATION_ANNOTATIONS) {
      noFields()
          .that()
          .haveNameMatching(".*TranslationId")
          .should()
          .beAnnotatedWith(annotation)
          .allowEmptyShould(true)
          .check(classesUnderTest);
    }
  }

  /**
   * 룰 ② — {@code Translation} 엔티티에서 부모로 나가는 연관을 두지 않는다.
   *
   * <p>단방향이 이 형태의 전제다 — "{@code translation}에서 부모로 나가는 참조가 없으므로 조회는 항상 부모 → 포인터 → {@code
   * translation} 단방향이다." 역방향 연관이 생기면 조회가 양방향이 되고, 번역 행을 지우는 트리거가 자기 참조를 통해 부모까지 건드릴 경로가 열린다.
   *
   * <p>금지 단언만 두면 엔티티가 아예 없을 때 공허하게 통과하므로, 마지막에 {@code Translation} 엔티티의 실재를 함께 요구한다.
   */
  @Test
  @DisplayName("번역 엔티티는 나가는 연관을 갖지 않는다")
  void translationEntityHasNoOutgoingAssociation() {
    for (String annotation : ASSOCIATION_ANNOTATIONS) {
      noFields()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleName("Translation")
          .should()
          .beAnnotatedWith(annotation)
          .allowEmptyShould(true)
          .check(classesUnderTest);
    }

    // 위 금지가 공허하게 통과하지 않도록 대상 엔티티의 실재를 함께 요구한다.
    classes()
        .that()
        .haveSimpleName("Translation")
        .should()
        .resideInAPackage("..entity..")
        .because("번역 행은 부모 → 번역 단방향으로만 읽힌다 — 그 읽기 주체가 되는 엔티티가 있어야 한다")
        .check(classesUnderTest);
  }

  /**
   * 룰 ③ — 엔티티에 하이버네이트 2차 캐시를 켜지 않는다.
   *
   * <p>번역 행을 지우는 주체가 <strong>앱이 아니라 DB 트리거</strong>라 캐시 무효화 훅이 발화하지 않는다. 캐시가 이미 사라진 행을 계속 돌려주고, 그
   * 상태는 재기동 전까지 스스로 낫지 않는다.
   *
   * <p>JPA 표준({@code @Cacheable})과 하이버네이트({@code @Cache}) 둘 다 막는다 — 한쪽만 막으면 다른 쪽으로 그대로 켜진다.
   */
  @Test
  @DisplayName("엔티티에 2차 캐시를 켜지 않는다")
  void entitiesDoNotEnableSecondLevelCache() {
    noClasses()
        .that()
        .resideInAPackage("..entity..")
        .should()
        .beAnnotatedWith("jakarta.persistence.Cacheable")
        .because("행 삭제 주체가 DB 트리거라 캐시는 사라진 번역 행을 계속 들고 있게 된다")
        .check(classesUnderTest);

    noClasses()
        .that()
        .resideInAPackage("..entity..")
        .should()
        .beAnnotatedWith("org.hibernate.annotations.Cache")
        .check(classesUnderTest);
  }

  /**
   * 룰 ④ — {@code @Transactional}은 트랜잭션 매니저를 이름으로 지목한다(클래스 부착분·메서드 부착분 모두).
   *
   * <p>지금 core-api의 매니저는 하나뿐이라 기본값으로도 동작한다. 그래서 <em>지금</em> 강제해야 한다 — 매니저가 둘 이상이 되는 시점에는 이미 이름 없는
   * {@code @Transactional}이 곳곳에 깔려 있고, 그때의 실패는 예외가 아니라 "엉뚱한 커넥션에 조용히 붙는 것"이다. 어드민의 크로스 DB 쓰기가 다중
   * DataSource로 확정돼 있어(트랜잭션 경계만 미결) 그 시점은 가정이 아니라 예정된 일이다.
   */
  @Test
  @DisplayName("service의 @Transactional은 트랜잭션 매니저를 명시한다")
  void transactionalNamesItsManager() {
    classes()
        .that()
        .resideInAPackage("..service..")
        .should(DECLARE_TRANSACTION_MANAGER)
        .check(classesUnderTest);
  }

  /**
   * 룰 ⑤ — {@code createdAt}·{@code updatedAt}은 {@code @Column(insertable = false)}로 받아만 온다.
   *
   * <p>이 값들의 원천은 DB의 {@code DEFAULT now()}다(SD-11). 그런데 <strong>평범하게 매핑하면 규약이 조용히 뒤집히는 것이 아니라 아예
   * 터진다</strong> — Hibernate가 INSERT 문에 그 컬럼을 실으면서 값이 없으면 NULL을 보내고, 컬럼이 {@code NOT NULL}이라
   * DEFAULT가 적용될 기회 없이 제약 위반이 된다(실측). {@code insertable = false}가 그 컬럼을 INSERT 문에서 통째로 빼야 DEFAULT가
   * 발화한다.
   *
   * <p>{@code createdAt}에는 {@code updatable = false}까지 요구한다 — 생성 시각은 정의상 갱신 대상이 아니고, 열어 두면 "값을 바로잡는
   * 코드"가 언젠가 생긴다. {@code updatedAt}은 열어 둔다: 갱신 시각의 소유는 쓰기 주체(어드민 · FDH-56)이고 PostgreSQL에는 UPDATE 자동
   * 갱신이 없어 누군가는 실제로 써야 한다.
   *
   * <p><strong>이 룰이 막지 못하는 것</strong>: 벌크 JPQL({@code UPDATE ... SET createdAt = ...})과 네이티브 SQL은
   * 엔티티 영속화 경로를 타지 않으므로 {@code insertable}·{@code updatable}이 관여하지 않는다(실측 — {@code updatable =
   * false}인 필드도 벌크로는 갱신된다). 그쪽은 이 룰 밖이고, 실제 차단은 DB 권한(컬럼 단위 {@code REVOKE})이 질 일이다.
   *
   * <p><strong>선언적 예외</strong> — SD-11은 FDH-26 스토리 장부 결정이라 아직 전역 정본이 아니다. develop에서 병렬로 진행된 슬라이스는
   * 다른 설계로 시각을 다룬다: users·policy 계열(FDH-28)은 <em>클록 주입</em>(생성자 {@code Instant now} 파라미터 — 테스트 가능성
   * 우선)이고, progress 계열(FDH-33)의 {@code createdAt}은 audit이 아니라 <em>도메인 이벤트 시각</em>이다(UNIQUE 키 구성원 ·
   * 병합 미래 캡 D-4 — 값 산출이 앱 로직). 그 슬라이스를 머지 해소에서 개조하는 것은 월권이라 명시 예외로 두고, SD-11 전역화 여부는 {@code
   * /merge-decisions} 합의에서 재론한다 — 합의가 SD-11 쪽이면 이 목록은 비워져야 한다.
   */
  @Test
  @DisplayName("createdAt·updatedAt은 insertable=false로 DB DEFAULT를 원천으로 둔다")
  void auditTimestampsAreWrittenByTheDatabase() {
    // TODO: 아래 예외 명단은 SD-11(시간 규약)이 전역 정본이 아니어서 존재한다 ·
    // 회수조건: /merge-decisions가 SD-11 전역화를 확정하면 명단을 비우고 해당 슬라이스를
    // insertable=false로 정합하며, 반대로 클록 주입 쪽으로 합의되면 룰 ⑤ 자체를 재서술한다.
    classes()
        .that()
        .resideInAPackage("..entity..")
        .and()
        .doNotBelongToAnyOf(
            com.yris.core.users.entity.User.class,
            com.yris.core.users.entity.UserProfile.class,
            com.yris.core.policy.entity.Policy.class,
            com.yris.core.policy.entity.PolicyDocument.class,
            com.yris.core.progress.entity.GuideProgress.class,
            com.yris.core.progress.entity.GuideRecentView.class)
        .should(DECLARE_DB_OWNED_AUDIT_TIMESTAMPS)
        .check(classesUnderTest);
  }

  /**
   * 룰 ⑥ — 엔티티의 시각 필드는 {@code Instant}다.
   *
   * <p>DB에 저장되는 모든 시각이 UTC+0이라는 규약(SD-11)의 코드 쪽 짝이다. {@code timestamptz} 컬럼을 {@code
   * LocalDateTime}으로 받으면 JDBC가 <strong>JVM 기본 타임존으로 벽시계 변환</strong>을 하며 절대시각이라는 성질이 그 경계에서 사라진다 —
   * 읽고 다시 쓰는 것만으로 값이 이동할 수 있고, 개발 장비(KST)와 서버(UTC)에서 다르게 동작한다. {@code Instant}는 애초에 타임존을 갖지 않는
   * 절대시각이라 변환할 것이 없다.
   *
   * <p>이름 방향과 타입 방향을 <strong>둘 다</strong> 본다: 이름만 보면 {@code publishedAt} 같은 새 필드를 놓치고, 타입만 보면
   * {@code createdAt}을 {@code String}으로 선언한 경우를 놓친다. {@code LocalDate}는 막지 않는다 — 달력 날짜는 시점이 아니라
   * 타임존을 물을 대상이 아니다.
   */
  @Test
  @DisplayName("엔티티의 시각 필드는 Instant다 — 벽시계 타입 금지")
  void entityTimestampsAreInstants() {
    for (String fieldName : AUDIT_TIMESTAMP_FIELDS) {
      fields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage("..entity..")
          .and()
          .haveName(fieldName)
          .should()
          .haveRawType(Instant.class)
          .because("timestamptz를 벽시계 타입으로 받으면 JVM 기본 타임존 변환이 끼어 절대시각이 아니게 된다")
          .allowEmptyShould(true)
          .check(classesUnderTest);
    }

    for (String type : WALL_CLOCK_TEMPORAL_TYPES) {
      noFields()
          .that()
          .areDeclaredInClassesThat()
          .resideInAPackage("..entity..")
          .should()
          .haveRawType(type)
          .because("%s 는 타임존을 담지 않아 저장된 값이 어느 순간인지 복원할 수 없다".formatted(type))
          .allowEmptyShould(true)
          .check(classesUnderTest);
    }
  }

  /** DB가 원천이거나 쓰기 주체가 소유하는 감사 시각 필드. 이름은 컬럼명({@code created_at})의 카멜 표기 그대로다. */
  private static final List<String> AUDIT_TIMESTAMP_FIELDS = List.of("createdAt", "updatedAt");

  /** 타임존을 담지 않거나 JVM 기본 타임존에 의존하는 시각 타입 — 클래스 리터럴 대신 이름으로 지목한다(레거시 타입 포함). */
  private static final List<String> WALL_CLOCK_TEMPORAL_TYPES =
      List.of(
          "java.time.LocalDateTime",
          "java.time.LocalTime",
          "java.util.Date",
          "java.util.Calendar",
          "java.sql.Timestamp");

  private static final ArchCondition<JavaClass> DECLARE_DB_OWNED_AUDIT_TIMESTAMPS =
      new ArchCondition<>("createdAt·updatedAt에 insertable=false를 선언해야 한다") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          for (JavaField field : item.getFields()) {
            if (!AUDIT_TIMESTAMP_FIELDS.contains(field.getName())) {
              continue;
            }
            evaluate(item, field, events);
          }
        }

        private void evaluate(JavaClass owner, JavaField field, ConditionEvents events) {
          if (!field.isAnnotatedWith(Column.class)) {
            events.add(
                SimpleConditionEvent.violated(
                    owner,
                    "%s 에 @Column이 없다 — insertable=false를 선언할 자리가 없다"
                        .formatted(field.getFullName())));
            return;
          }
          Column column = field.getAnnotationOfType(Column.class);
          if (column.insertable()) {
            events.add(
                SimpleConditionEvent.violated(
                    owner,
                    """
                    %s 가 insertable=true다 — Hibernate가 INSERT에 NULL을 실어 보내 DB DEFAULT now()가 발화하지 못하고 \
                    NOT NULL 위반으로 터진다. 벌크 JPQL·네이티브 SQL은 이 룰 밖이다(엔티티 영속화 경로가 아니라 insertable이 관여하지 않는다).\
                    """
                        .formatted(field.getFullName())));
          }
          if ("createdAt".equals(field.getName()) && column.updatable()) {
            events.add(
                SimpleConditionEvent.violated(
                    owner,
                    "%s 가 updatable=true다 — 생성 시각은 갱신 대상이 아니다(updatedAt과 달리 쓰기 주체도 고치지 않는다)"
                        .formatted(field.getFullName())));
          }
        }
      };

  private static final ArchCondition<JavaClass> DECLARE_TRANSACTION_MANAGER =
      new ArchCondition<>("@Transactional에 트랜잭션 매니저를 명시해야 한다") {
        @Override
        public void check(JavaClass item, ConditionEvents events) {
          if (item.isAnnotatedWith(Transactional.class)) {
            evaluate(item, item.getAnnotationOfType(Transactional.class), item.getName(), events);
          }
          for (JavaMethod method : item.getMethods()) {
            if (method.isAnnotatedWith(Transactional.class)) {
              evaluate(
                  item,
                  method.getAnnotationOfType(Transactional.class),
                  method.getFullName(),
                  events);
            }
          }
        }

        private void evaluate(
            JavaClass owner, Transactional annotation, String target, ConditionEvents events) {
          boolean named =
              !annotation.transactionManager().isBlank() || !annotation.value().isBlank();
          if (named) {
            return;
          }
          events.add(
              SimpleConditionEvent.violated(
                  owner,
                  "%s 의 @Transactional이 트랜잭션 매니저를 명시하지 않는다 — 매니저가 둘 이상이 되는 순간 기본 매니저에 조용히 붙는다"
                      .formatted(target)));
        }
      };
}
