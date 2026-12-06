package com.yris.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.cowatch.CowatchDatabaseNames;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.JpaTransactionManager;

/**
 * 다중 DataSource 배선이 실제로 맞는지 확인한다(D-37 2항 — 어드민만 4개 논리 DB에 직접 접근).
 *
 * <p>이 레포에는 아직 크로스 DB를 읽는 코드가 없다. 그래서 assert 하는 것은 "무엇을 읽는가"가 아니라 <strong>어디에 붙었고 무엇을 건드리지
 * 않는가</strong>다 — 다중 DataSource의 대표 사고 세 가지(catalog 오배선 · 남의 DB에 Flyway · 트랜잭션 매니저 오바인딩)가 전부 여기서
 * 잡힌다.
 */
@PostgresSpringBootTest
class CrossDatabaseWiringIT {

  @Autowired private DataSource dataSource; // primary

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @Autowired
  @Qualifier("cowatchDataSource")
  private DataSource cowatchDataSource;

  @Autowired
  @Qualifier("chatbotDataSource")
  private DataSource chatbotDataSource;

  @Autowired
  @Qualifier("coreTransactionManager")
  private JpaTransactionManager coreTxManager;

  @Autowired
  @Qualifier("cowatchTransactionManager")
  private JpaTransactionManager cowatchTxManager;

  @Autowired
  @Qualifier("guideGenTransactionManager")
  private JpaTransactionManager guideGenTxManager;

  @Autowired private JdbcClient guideGenJdbcClient;

  @Test
  @DisplayName("다섯 DataSource가 각자의 논리 DB에 붙는다 (FDH-230 케이스 1)")
  void eachDataSourceConnectsToItsOwnDatabase() throws Exception {
    assertThat(catalogOf(dataSource)).isEqualTo("yris_admin");
    assertThat(catalogOf(coreDataSource)).isEqualTo("yris_core");
    assertThat(catalogOf(guideGenDataSource)).isEqualTo("yris_guide_gen");
    assertThat(catalogOf(cowatchDataSource)).isEqualTo("yris_cowatch");
    assertThat(catalogOf(chatbotDataSource)).isEqualTo("yris_chatbot");
  }

  /**
   * Flyway가 남의 DB로 새지 않았는가 — 이 PR의 핵심 가드.
   *
   * <p>{@code @Primary}가 빠지면 Flyway 오토컨피그의 {@code getIfUnique()}가 {@code null}을 받고 {@code
   * spring.datasource.url} 프로퍼티로 새 커넥션을 열어 마이그레이션한다. 그 폴백은 조용해서, 프로퍼티가 바뀌는 순간 엉뚱한 DB에 이력 테이블이 생긴다.
   * 스키마 소유(D-37 5항)가 깨지는 경로가 정확히 이것이다.
   */
  @Test
  @DisplayName("Flyway 이력 테이블은 yris_admin에만 있다")
  void flywayTouchesOnlyAdminDatabase() {
    assertThat(hasFlywayHistory(dataSource)).as("어드민 DB에는 Flyway가 돌아야 한다").isTrue();
    assertThat(hasFlywayHistory(coreDataSource))
        .as("yris_core 의 스키마 소유자는 yris-core-api 다 — 어드민이 마이그레이션을 걸면 안 된다")
        .isFalse();
    assertThat(hasFlywayHistory(guideGenDataSource))
        .as("yris_guide_gen 의 스키마 소유자는 yris-guide-generator 다")
        .isFalse();
    assertThat(hasFlywayHistory(cowatchDataSource))
        .as("yris_cowatch 의 스키마 소유자는 yris-cowatch-api 다 (FDH-230 케이스 1)")
        .isFalse();
    assertThat(hasFlywayHistory(chatbotDataSource))
        .as("yris_chatbot 의 스키마 소유자는 yris-chatbot-api 다 (FDH-356)")
        .isFalse();
  }

  /**
   * 두 매니저는 이제 JPA 매니저다 — 작품 등록(FDH-135)이 첫 core·guide_gen 엔티티를 만들며 승격시켰다.
   *
   * <p>승격돼도 확인할 것은 같다: 각자 <strong>자기 DataSource</strong>를 들고 있는가. 다만 그 값의 출처가 바뀌었다 — 직접 주입받는 대신
   * {@code JpaTransactionManager}가 EMF에서 되짚는다. 그 되짚기가 어긋나면 크로스 DB 쓰기가 엉뚱한 커넥션으로 나가면서도 예외는 나지 않는다.
   */
  @Test
  @DisplayName("트랜잭션 매니저가 각자 자기 DataSource를 들고 있다")
  void transactionManagersBindToTheirOwnDataSource() {
    assertThat(coreTxManager.getDataSource()).isSameAs(coreDataSource);
    assertThat(guideGenTxManager.getDataSource()).isSameAs(guideGenDataSource);
    assertThat(cowatchTxManager.getDataSource()).isSameAs(cowatchDataSource);
  }

  /**
   * 같이보기 작품·회차 표(FDH-230)가 형제 cowatch-api 마이그레이션 원본에서 실제로 적재됐는가 — 그리고 코드가 이름으로 짚는 제약·함수가 그 표에 있는가.
   *
   * <p>409 변환은 제약 이름 문자열로 한다(SPEC §5.5). 소유 레포가 이름을 바꾸면 변환이 조용히 500으로 새므로, 그 어긋남을 여기서 먼저 빨갛게 만든다.
   */
  @Test
  @DisplayName("yris_cowatch에 표 셋과 코드가 짚는 제약 아홉·정규화 함수가 실재한다 (FDH-230 케이스 2)")
  void cowatchCatalogTablesAndNamesExist() {
    JdbcClient client = JdbcClient.create(cowatchDataSource);
    assertThat(tableExists(client, "cowatch_title")).isTrue();
    assertThat(tableExists(client, "cowatch_netflix_title")).isTrue();
    assertThat(tableExists(client, "cowatch_episode")).isTrue();

    List<String> constraintsAndIndexes =
        client
            .sql(
                """
                SELECT conname FROM pg_constraint
                UNION SELECT indexname FROM pg_indexes WHERE schemaname = 'public'
                """)
            .query(String.class)
            .list();
    assertThat(constraintsAndIndexes).containsAll(CowatchDatabaseNames.CONSTRAINT_NAMES);
    assertThat(functionExists(client, "public", CowatchDatabaseNames.SEARCH_NORM_FUNCTION))
        .isTrue();
  }

  /**
   * 챗봇 기록 조회(FDH-356)가 읽는 표와 칸이 형제 chatbot-api 스키마 스냅샷에서 실제로 적재됐는가.
   *
   * <p>소유 레포가 표나 이 기능이 더한 칸을 지우거나 개명하면 조회가 503으로 멈추므로, 어드민 CI 에서 먼저 빨개져야 한다(ARCH-FDH-356 §7).
   */
  @Test
  @DisplayName("yris_chatbot에 챗봇 기록 조회(FDH-356)가 읽는 표·칸이 실재한다")
  void chatbotTablesAreLoadedFromSnapshot() {
    JdbcClient client = JdbcClient.create(chatbotDataSource);
    assertThat(tableExists(client, "conversation")).isTrue();
    assertThat(tableExists(client, "turn")).isTrue();
    assertThat(tableExists(client, "model_price")).isTrue();
    for (String column : List.of("anime_id", "trace_id", "first_sentence_ms", "duration_ms")) {
      assertThat(columnExists(client, "turn", column)).as(column).isTrue();
    }
  }

  /**
   * core 스키마가 소유 레포의 원본에서 실제로 적재됐는가.
   *
   * <p>형제 레포 경로가 틀렸거나 SQL 적재가 0건이면 여기서 드러난다 — 빈 스키마 위에서 초록이 되는 것을 막는 assert 다. core가 이 테이블을 지우거나
   * 이름을 바꾸면 어드민 CI가 먼저 빨개진다(스키마 = 서비스 간 계약).
   */
  @Test
  @DisplayName("yris_core에 소유 레포의 작품 축 테이블이 실재한다")
  void coreSchemaIsLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "anime")).isTrue();
    assertThat(tableExists(coreClient, "episode")).isTrue();
    assertThat(tableExists(coreClient, "translation")).isTrue();
  }

  /**
   * 큐레이션 저작이 읽고 쓰는 core 표.
   *
   * <p>어드민의 슬라이스가 늘 때마다 그 슬라이스가 닿는 표를 여기에 더한다 — 스키마 소유자는 core이고, 이 네 표가 어드민이 <strong>직접 쓰는</strong>
   * 첫 core 표다. 소유 레포가 그것을 지우거나 개명하면 섹션 저작·게시 반영이 통째로 멈추므로, 그 어긋남은 어드민 CI에서 먼저 빨개져야 한다.
   */
  @Test
  @DisplayName("yris_core에 큐레이션 저작이 쓰는 표가 실재한다")
  void coreCurationTablesAreLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "curation_section")).isTrue();
    assertThat(tableExists(coreClient, "curation_item")).isTrue();
    assertThat(tableExists(coreClient, "curation_published")).isTrue();
    assertThat(tableExists(coreClient, "curation_release_event")).isTrue();
  }

  /**
   * 문의 처리(FDH-217)가 읽고 쓰는 core 표.
   *
   * <p>접수 서버가 세우는 네 표를 어드민이 그대로 읽고, 그중 {@code inquiry}의 처리 열만 쓴다. 소유 레포가 그것을 지우거나 개명하면 문의 화면이 통째로
   * 멈추므로 어드민 CI 에서 먼저 빨개져야 한다.
   */
  @Test
  @DisplayName("yris_core에 문의 처리(FDH-217)가 쓰는 표가 실재한다")
  void coreInquiryTablesAreLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "inquiry")).isTrue();
    assertThat(tableExists(coreClient, "inquiry_category")).isTrue();
    assertThat(tableExists(coreClient, "user_email")).isTrue();
    assertThat(tableExists(coreClient, "visitor_email")).isTrue();
  }

  /**
   * 약관·처리방침 관리(FDH-290)가 읽고 쓰는 core 표.
   *
   * <p>어드민은 «지금 시행»으로 버전과 한·영 본문을 만들고 정책 행을 잠근다. 소유 레포가 셋 중 하나를 지우거나 개명하면 시행이 통째로 멈추므로 어드민 CI 에서 먼저
   * 빨개져야 한다(SPEC-FDH-289-admin-be 케이스 34).
   */
  @Test
  @DisplayName("yris_core에 정책 버전 관리(FDH-290)가 쓰는 표가 실재한다 (케이스 34)")
  void corePolicyTablesAreLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "policy")).isTrue();
    assertThat(tableExists(coreClient, "policy_version")).isTrue();
    assertThat(tableExists(coreClient, "policy_document")).isTrue();
  }

  /**
   * 회원 관리(FDH-296)가 읽고 쓰는 core 표.
   *
   * <p>회원 표 넷을 읽고 그중 {@code user_profiles}의 닉네임·코드·{@code updated_at}만 쓴다. 소유 레포가 그것을 지우거나 개명하면 회원
   * 화면이 통째로 멈추므로 어드민 CI 에서 먼저 빨개져야 한다(SPEC-FDH-294-admin-be 케이스 64).
   */
  @Test
  @DisplayName("yris_core에 회원 관리(FDH-296)가 쓰는 표가 실재한다 (케이스 64)")
  void coreMemberTablesAreLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "users")).isTrue();
    assertThat(tableExists(coreClient, "user_profiles")).isTrue();
    assertThat(tableExists(coreClient, "credential")).isTrue();
    assertThat(tableExists(coreClient, "user_email")).isTrue();
    assertThat(columnExists(coreClient, "user_email", "replaced_at")).isTrue();
    assertThat(columnExists(coreClient, "users", "created_at")).isTrue();
  }

  /**
   * 테스트 스키마가 core Java 마이그레이션(V19·V21)의 결과까지 운영과 같다.
   *
   * <p>원본 {@code .sql}만 적재하면 {@code nickname_code}가 {@code VARCHAR(6)}·NULL 허용으로 남는다. 회원 관리가 그 칸에
   * 숫자를 쓰므로 형태를 직접 센다(SPEC-FDH-294-admin-be 케이스 65).
   */
  @Test
  @DisplayName("user_profiles.nickname_code 는 bigint NOT NULL, nickname 은 NOT NULL 이다 (케이스 65)")
  void userProfileNicknameColumnsMatchProduction() {
    List<Map<String, Object>> columns =
        JdbcClient.create(coreDataSource)
            .sql(
                """
                SELECT column_name, data_type, is_nullable
                  FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = 'user_profiles'
                   AND column_name IN ('nickname', 'nickname_code')
                 ORDER BY column_name
                """)
            .query()
            .listOfRows();

    assertThat(columns).hasSize(2);
    assertThat(columns.get(0).get("column_name")).isEqualTo("nickname");
    assertThat(columns.get(0).get("is_nullable")).isEqualTo("NO");
    assertThat(columns.get(1).get("column_name")).isEqualTo("nickname_code");
    assertThat(columns.get(1).get("data_type")).isEqualTo("bigint");
    assertThat(columns.get(1).get("is_nullable")).isEqualTo("NO");
  }

  /**
   * 닉네임 검토가 읽고 쓰는 core 표({@code V27__create_nickname_ai_review.sql}).
   *
   * <p>목록은 점수 넷·질문별 기준값 셋·판정 시각을 읽고, 확인·어드민 닉네임 변경은 검토 칸 넷을 쓴다. 소유 레포가 그것을 지우거나 개명하면 검토 화면과 어드민 닉네임
   * 변경이 함께 멈추므로 어드민 CI 에서 먼저 빨개져야 한다. {@code max_score}가 생성 칼럼인 것도 본다 — 일반 칼럼이 되면 점수를 쓰는
   * 쪽(core-api)이 따로 맞춰야 해 정렬 키가 어긋날 수 있다.
   */
  @Test
  @DisplayName(
      "케이스 57 — yris_core에 닉네임 검토가 쓰는 nickname_ai_review 표와 질문별 기준값 세 칸이 실재하고, 옛 threshold 칸은 없고, max_score는 생성 칼럼이다")
  void coreNicknameReviewTableIsLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "nickname_ai_review")).isTrue();
    for (String column :
        List.of(
            "user_profile_id",
            "nickname",
            "inappropriate",
            "political",
            "impersonation",
            "max_score",
            "inappropriate_threshold",
            "political_threshold",
            "impersonation_threshold",
            "judged_at",
            "status",
            "reviewed_at",
            "reviewed_by",
            "reviewed_via")) {
      assertThat(columnExists(coreClient, "nickname_ai_review", column)).as(column).isTrue();
    }
    assertThat(columnExists(coreClient, "nickname_ai_review", "threshold"))
        .as("기준값은 질문별 세 칸이다(LD-4) — 한 칸 threshold 는 없다")
        .isFalse();
    String generated =
        coreClient
            .sql(
                """
                SELECT is_generated FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = 'nickname_ai_review'
                   AND column_name = 'max_score'
                """)
            .query(String.class)
            .single();
    assertThat(generated).isEqualTo("ALWAYS");
  }

  @Test
  @DisplayName("guide_gen 함수 호출 창구는 JdbcClient다")
  void guideGenIsReachedThroughJdbcClient() {
    Integer one = guideGenJdbcClient.sql("SELECT 1").query(Integer.class).single();
    assertThat(one).isEqualTo(1);
  }

  /**
   * guide_gen 스키마가 소유 레포의 원본에서 실제로 적재됐는가.
   *
   * <p>어드민이 읽고 쓰는 표면은 {@code contract} 스키마의 뷰·함수뿐이다(raw 테이블은 운영에서 GRANT가 없다). 파이프라인이 그 계약 표면을 지우거나
   * 이름·시그니처를 바꾸면 여기서 먼저 빨간불이 켜진다 — core와 같은 이유로 사본을 두지 않는다.
   */
  @Test
  @DisplayName("yris_guide_gen에 소유 레포의 contract 계약 표면이 실재한다")
  void guideGenContractSurfaceIsLoadedFromOwningRepository() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_job_status")).isTrue();
    assertThat(relationExists(client, "contract", "v_review_queue")).isTrue();
    assertThat(functionExists(client, "contract", "promote_views")).isTrue();
    assertThat(functionExists(client, "contract", "enqueue_review_command")).isTrue();
  }

  /**
   * 작품 등록(FDH-171)이 쓰는 계약 표면.
   *
   * <p>어드민의 슬라이스가 늘 때마다 그 슬라이스가 읽고 쓰는 뷰·함수를 여기에 더한다 — 계약 표면의 실재를 보는 자리가 이 테스트 하나이기 때문이다. 등록/철회는 뷰가
   * 아니라 함수가 창구다(raw 테이블 GRANT가 없다).
   */
  @Test
  @DisplayName("yris_guide_gen에 작품 등록(FDH-171)이 쓰는 계약 표면이 실재한다")
  void guideGenOnboardingContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_onboarding_registration")).isTrue();
    assertThat(relationExists(client, "contract", "v_anime_job_progress")).isTrue();
    assertThat(functionExists(client, "contract", "register_onboarding_config")).isTrue();
    assertThat(functionExists(client, "contract", "withdraw_onboarding_config")).isTrue();
  }

  /**
   * 잡 발주(FDH-161)가 쓰는 계약 표면.
   *
   * <p>발주는 뷰 셋을 한 쿼리로 읽는다 — 등록 설정과 잡 진행은 작품 등록이 이미 여기 걸어 두었고, <strong>작품 메타 뷰가 이 슬라이스에서 새로 쓰이는
   * 표면</strong>이다. 표시명이 그 뷰에서 나오므로 파이프라인이 그것을 지우거나 개명하면 목록·발주가 함께 멈춘다.
   */
  @Test
  @DisplayName("yris_guide_gen에 잡 발주(FDH-161)가 쓰는 계약 표면이 실재한다")
  void guideGenJobLaunchContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_anime_meta")).isTrue();
  }

  /**
   * 대시보드 조회(FDH-157)가 쓰는 계약 표면.
   *
   * <p>뷰 넷을 한 조회로 엮는다 — 앞선 슬라이스가 셋을 이미 걸어 두었고, <strong>검수 작업대 뷰가 이 슬라이스에서 새로 쓰이는 표면</strong>이다. 검수
   * 대기 수치가 그 뷰에서 나오므로 파이프라인이 그것을 지우거나 개명하면 요약 타일과 목록 행이 함께 멈춘다.
   */
  @Test
  @DisplayName("yris_guide_gen에 대시보드 조회(FDH-157)가 쓰는 계약 표면이 실재한다")
  void guideGenDashboardContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_onboarding_registration")).isTrue();
    assertThat(relationExists(client, "contract", "v_anime_job_progress")).isTrue();
    assertThat(relationExists(client, "contract", "v_anime_meta")).isTrue();
    assertThat(relationExists(client, "contract", "v_review_queue")).isTrue();
  }

  /**
   * 작품 개요 탭(FDH-159)이 쓰는 계약 표면.
   *
   * <p>이 탭이 새로 쓰는 표면이 여섯이다 — 잡 상태·명령 생애·자막 축 둘은 화면 영역이 직접 읽고, 표기 등재와 삽입곡 링크는 <strong>대상 라벨에 이름을
   * 붙이려고</strong> 읽는다(대상 키가 기계용 식별자라 화면이 풀 수 없다). 쓰기는 계약 함수 둘뿐이며, 그 둘이 사라지거나 시그니처가 바뀌면 취소 버튼이 통째로
   * 멈춘다.
   */
  @Test
  @DisplayName("yris_guide_gen에 작품 개요 탭(FDH-159)이 쓰는 계약 표면이 실재한다")
  void guideGenAnimeOverviewContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_job_status")).isTrue();
    assertThat(relationExists(client, "contract", "v_admin_activity")).isTrue();
    assertThat(relationExists(client, "contract", "v_subtitle_mapping")).isTrue();
    assertThat(relationExists(client, "contract", "v_subtitle_absence_queue")).isTrue();
    assertThat(relationExists(client, "contract", "v_glossary")).isTrue();
    assertThat(relationExists(client, "contract", "v_song_link")).isTrue();
    assertThat(functionExists(client, "contract", "request_job_cancel")).isTrue();
    assertThat(functionExists(client, "contract", "cancel_review_command")).isTrue();
  }

  /**
   * 활동 기록 탭(FDH-144)이 쓰는 계약 표면 3종 — 등록 표면(작품 존재 판정)과 이력 뷰 두 장(명령 생애·뷰 상태 전이).
   *
   * <p>전이 뷰는 이 탭이 처음 매핑한다({@code ViewTransitionView}). 뷰가 사라지거나 이름이 바뀌면 상태 전이 서브 탭이 통째로 503이 된다.
   */
  @Test
  @DisplayName("yris_guide_gen에 활동 기록 탭(FDH-144)이 쓰는 계약 표면이 실재한다")
  void guideGenActivityLogContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_onboarding_registration")).isTrue();
    assertThat(relationExists(client, "contract", "v_admin_activity")).isTrue();
    assertThat(relationExists(client, "contract", "v_view_transition")).isTrue();
  }

  /**
   * 작품 회차 메타 탭(FDH-181)이 쓰는 계약 표면 5종.
   *
   * <p>이 탭이 새로 쓰는 것은 소스 매핑 표면과 제목 교정 함수다. 나머지 셋(작품 메타 뷰·명령 생애 뷰·명령 적재 함수)은 앞선 슬라이스가 이미 걸어 두었지만
   * <strong>여기서 다시 확인한다</strong> — 이 탭이 그것들에 기대는 방식이 앞선 슬라이스와 달라(회차 행 읽기·소스 매핑 확정 유형 적재), 앞선 검사가
   * 사라져도 이 탭의 의존은 남는다.
   */
  @Test
  @DisplayName("yris_guide_gen에 작품 회차 메타(FDH-181)가 쓰는 계약 표면이 실재한다")
  void guideGenAnimeMetadataContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_anime_meta")).isTrue();
    assertThat(relationExists(client, "contract", "v_source_mapping")).isTrue();
    assertThat(relationExists(client, "contract", "v_admin_activity")).isTrue();
    assertThat(functionExists(client, "contract", "correct_anime_meta")).isTrue();
    assertThat(functionExists(client, "contract", "enqueue_review_command")).isTrue();
  }

  /**
   * 작품 게시(FDH-183)가 쓰는 계약 표면 5종.
   *
   * <p>이 슬라이스가 새로 쓰는 것은 넷이다 — 승격 큐·판 목록·시즌 구간 세 뷰와 전이 함수 하나. 검수 작업대 뷰는 앞선 슬라이스가 이미 걸어 두었지만
   * <strong>여기서 다시 확인한다</strong>: 이 탭이 그 뷰에 기대는 방식이 다르다(신호 6종과 판 번호를 읽는다).
   *
   * <p>여기 더하지 않으면 파이프라인이 그 표면을 지우거나 개명해도 <strong>CI가 초록이다</strong>. 그 어긋남은 배포 뒤 첫 게시에서야 드러난다.
   */
  @Test
  @DisplayName("yris_guide_gen에 작품 게시(FDH-183)가 쓰는 계약 표면이 실재한다")
  void guideGenPublishContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_review_queue")).isTrue();
    assertThat(relationExists(client, "contract", "v_promotion_queue")).isTrue();
    assertThat(relationExists(client, "contract", "v_view_versions")).isTrue();
    assertThat(relationExists(client, "contract", "v_anime_season_axis")).isTrue();
    assertThat(functionExists(client, "contract", "promote_views")).isTrue();
  }

  /**
   * 블록 검수(FDH-167)가 쓰는 계약 표면 8종 — 뷰 넷과 함수 넷.
   *
   * <p>이 슬라이스가 새로 쓰는 것은 카드 지목 뷰와 검역 유지 확인·판 선택 두 함수다. 나머지(검수 작업대·판 목록·명령 생애 뷰, 전이·적재 함수)는 앞선 슬라이스가
   * 이미 걸어 두었지만 <strong>여기서 다시 확인한다</strong> — 이 화면이 그것들에 기대는 방식이 다르다(본문·사유 JSONB 전량, 판 축 열 가산, 지침
   * 인자).
   */
  @Test
  @DisplayName("yris_guide_gen에 블록 검수(FDH-167)가 쓰는 계약 표면이 실재한다")
  void guideGenBlockReviewContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_review_queue")).isTrue();
    assertThat(relationExists(client, "contract", "v_review_card_target")).isTrue();
    assertThat(relationExists(client, "contract", "v_view_versions")).isTrue();
    assertThat(relationExists(client, "contract", "v_admin_activity")).isTrue();
    assertThat(functionExists(client, "contract", "promote_views")).isTrue();
    assertThat(functionExists(client, "contract", "confirm_quarantine_hold")).isTrue();
    assertThat(functionExists(client, "contract", "select_view_version")).isTrue();
    assertThat(functionExists(client, "contract", "enqueue_review_command")).isTrue();
  }

  /**
   * 원천 사실 목록이 쓰는 계약 표면 — 뷰 다섯과 명령 함수 둘, 기존 뷰 둘에 붙은 열 넷.
   *
   * <p>열 넷은 앞선 표면의 끝에 붙은 것이라 뷰 실재만으로는 드러나지 않는다 — 소유 레포가 그 열을 빼면 목록 배지·대기 명령 행의 소화 실패가 조용히 사라진다.
   */
  @Test
  @DisplayName("yris_guide_gen에 원천 사실 목록이 쓰는 계약 표면과 가산 열이 실재한다")
  void guideGenFactListContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    for (String view :
        List.of(
            "v_delta_fact",
            "v_delta_fact_view_use",
            "v_delta_fact_evidence",
            "v_delta_field_rule",
            "v_view_rebuild_pending")) {
      assertThat(relationExists(client, "contract", view)).as(view).isTrue();
    }
    assertThat(functionExists(client, "contract", "enqueue_review_command")).isTrue();
    assertThat(functionExists(client, "contract", "cancel_review_command")).isTrue();
    assertThat(viewColumnExists(client, "v_review_queue", "rebuild_pending")).isTrue();
    assertThat(viewColumnExists(client, "v_review_queue", "rebuild_pending_at")).isTrue();
    assertThat(viewColumnExists(client, "v_admin_activity", "last_digest_failure")).isTrue();
    assertThat(viewColumnExists(client, "v_admin_activity", "last_digest_failed_at")).isTrue();
  }

  /**
   * 공개 회차 탭이 쓰는 계약 표면 — 뷰 둘과 함수 셋, 다시 만들어질 뷰 기록에 붙은 까닭 열 하나.
   *
   * <p>함수는 인자 수까지 본다. 어드민은 저장·되돌리기를 인자 다섯(행위자·사유 포함)으로 부르므로, 파이프라인 쪽 체크아웃이 낡아 인자 수가 다르면 저장이 «그런 함수가
   * 없다»로 멈춘다. 까닭 열은 앞선 표면의 끝에 붙은 것이라 뷰 실재만으로는 드러나지 않는다.
   */
  @Test
  @DisplayName("yris_guide_gen에 공개 회차 탭이 쓰는 계약 표면과 가산 열이 실재한다")
  void guideGenNameRevealContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    for (String view :
        List.of(
            "v_name_reveal",
            "v_name_reveal_change",
            "v_name_reveal_hold",
            "v_view_rebuild_pending")) {
      assertThat(relationExists(client, "contract", view)).as(view).isTrue();
    }
    assertThat(viewColumnExists(client, "v_view_rebuild_pending", "origin")).isTrue();
    assertThat(viewColumnExists(client, "v_name_reveal", "group_masked_count")).isTrue();
    for (String function :
        List.of("preview_name_reveal", "save_name_reveal", "revert_name_reveal")) {
      assertThat(functionExists(client, "contract", function)).as(function).isTrue();
    }
    assertThat(
            client
                .sql(
                    """
                    SELECT p.proname || '/' || p.pronargs FROM pg_proc p
                      JOIN pg_namespace n ON n.oid = p.pronamespace
                     WHERE n.nspname = 'contract' AND p.proname LIKE '%name_reveal'
                     ORDER BY p.proname
                    """)
                .query(String.class)
                .list())
        .containsExactly("preview_name_reveal/3", "revert_name_reveal/5", "save_name_reveal/5");
  }

  /**
   * 줄거리 원천 설정(FDH-135 · SPEC-FDH-135-plot-basis-api)이 쓰는 계약 표면 — 회차별 원천 뷰와 등록 함수의 회차 지정 인자.
   *
   * <p>등록 함수는 이름만으로는 부족하다. 어드민이 인자 10개로 부르므로, 파이프라인 쪽 체크아웃이 낡아 인자 9개 판이 남아 있으면 등록 전체가 «그런 함수가 없다»로
   * 멈춘다 — 그 어긋남이 어드민 CI에서 먼저 빨개져야 한다.
   */
  @Test
  @DisplayName("yris_guide_gen에 줄거리 원천 설정(FDH-135)이 쓰는 계약 표면이 실재한다")
  void guideGenPlotBasisContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_episode_plot_basis")).isTrue();
    assertThat(
            client
                .sql(
                    """
                    SELECT p.pronargs FROM pg_proc p
                      JOIN pg_namespace n ON n.oid = p.pronamespace
                     WHERE n.nspname = 'contract' AND p.proname = 'register_onboarding_config'
                    """)
                .query(Integer.class)
                .list())
        .containsExactly(10);
  }

  /**
   * 등장인물 탭(FDH-368 · SPEC-FDH-355-identity-api · -split)이 쓰는 계약 표면 — 인물·출연 목록 뷰 둘과 인물 뷰 끝의 나누기 열 셋,
   * 그리고 적재·취소 함수가 받는 등장인물 결정 8종.
   *
   * <p>적재·취소 함수는 이름이 예전부터 있어 실재만으로는 부족하다. 8종이 명령 표의 유형 제약에 들어 있는지를 본다 — 파이프라인 쪽 체크아웃이 낡으면 이 탭의 적재가
   * 전부 계약의 유형 거절로 끝난다. 나누기 열은 앞선 뷰의 끝에 붙은 것이라 뷰 실재만으로는 드러나지 않는다.
   */
  @Test
  @DisplayName("yris_guide_gen에 등장인물 탭(FDH-368)이 쓰는 계약 표면이 실재한다")
  void guideGenCharacterContractSurfaceExists() {
    JdbcClient client = JdbcClient.create(guideGenDataSource);
    assertThat(relationExists(client, "contract", "v_character_identity")).isTrue();
    assertThat(relationExists(client, "contract", "v_character_cast")).isTrue();
    for (String column : List.of("split_from_episode", "split_into", "split_source")) {
      assertThat(viewColumnExists(client, "v_character_identity", column)).as(column).isTrue();
    }
    assertThat(viewColumnExists(client, "v_admin_activity", "last_digest_failure")).isTrue();
    assertThat(
            client
                .sql(
                    """
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                     WHERE conrelid = 'review_command'::regclass
                       AND conname = 'review_command_command_type_ck'
                    """)
                .query(String.class)
                .single())
        .contains(
            ContractFunctionSql.CHARACTER_DECISION_TYPES.stream().map("'%s'"::formatted).toList());
  }

  /**
   * 작품 게시가 <strong>직접 쓰는</strong> core 표.
   *
   * <p>메타 게시가 시즌·회차·번역 세 표에 INSERT하고, 공개 토글이 작품·회차 두 표를 UPDATE한다. 소유 레포가 그것을 지우거나 개명하면 게시 실행이 통째로
   * 멈추므로, 그 어긋남은 어드민 CI에서 먼저 빨개져야 한다.
   */
  @Test
  @DisplayName("yris_core에 작품 게시(FDH-183)가 쓰는 표와 컬럼이 실재한다")
  void corePublishTablesAreLoadedFromOwningRepository() {
    JdbcClient coreClient = JdbcClient.create(coreDataSource);
    assertThat(tableExists(coreClient, "season")).isTrue();
    assertThat(tableExists(coreClient, "episode")).isTrue();
    assertThat(columnExists(coreClient, "episode", "publish_status")).isTrue();
    assertThat(columnExists(coreClient, "translation", "jp_text"))
        .as("타 스토리가 세우는 열이다 — 이쪽 체크아웃이 낡으면 여기서 먼저 빨개진다")
        .isTrue();
  }

  /**
   * 메타 게시 시각 컬럼의 <strong>형태</strong>가 계약이다.
   *
   * <p>실재만으로는 부족하다. {@code NULL}이 「한 번도 올린 적 없음」을 뜻하고 그것이 곧 블록 게시 차단의 근거라(ARCH-FDH-146 §4.3 불변식 2),
   * 기본값이 붙거나 {@code NOT NULL}이 되면 그 구분 자체가 사라진다 — 코드는 그대로인데 차단이 조용히 풀린다.
   */
  @Test
  @DisplayName("anime.meta_published_at은 기본값 없는 nullable timestamptz다")
  void metaPublishedAtKeepsItsNullableShape() {
    Map<String, Object> column =
        JdbcClient.create(coreDataSource)
            .sql(
                """
                SELECT data_type, is_nullable, column_default
                  FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = 'anime'
                   AND column_name = 'meta_published_at'
                """)
            .query()
            .singleRow();

    assertThat(column.get("data_type")).isEqualTo("timestamp with time zone");
    assertThat(column.get("is_nullable")).as("NULL = 미적재라는 뜻이 여기 걸려 있다").isEqualTo("YES");
    assertThat(column.get("column_default")).as("기본값이 붙으면 미적재를 표현할 수 없다").isNull();
  }

  /**
   * 그 표에 그 컬럼이 있는가.
   *
   * <p>표 실재만으로는 부족한 자리가 있다 — {@code anime.meta_published_at}은 이 슬라이스가 소유 레포에 더한 컬럼이고, {@code
   * translation.jp_text}는 <strong>타 스토리가 세운</strong> 컬럼이라 이쪽 체크아웃이 낡으면 조용히 사라진다.
   */
  private static boolean columnExists(JdbcClient client, String table, String column) {
    Long count =
        client
            .sql(
                """
                SELECT count(*) FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = :table AND column_name = :column
                """)
            .param("table", table)
            .param("column", column)
            .query(Long.class)
            .single();
    return count != null && count > 0;
  }

  private static String catalogOf(DataSource dataSource) throws Exception {
    try (var connection = dataSource.getConnection()) {
      return connection.getCatalog();
    }
  }

  private static boolean hasFlywayHistory(DataSource dataSource) {
    return tableExists(JdbcClient.create(dataSource), "flyway_schema_history");
  }

  private static boolean tableExists(JdbcClient client, String table) {
    return Boolean.TRUE.equals(
        client
            .sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM information_schema.tables
                   WHERE table_schema = 'public' AND table_name = :table)
                """)
            .param("table", table)
            .query(Boolean.class)
            .single());
  }

  /** 뷰·테이블 실재 확인 — 스키마를 명시한다({@code contract} 표면은 public이 아니다). */
  private static boolean relationExists(JdbcClient client, String schema, String relation) {
    return Boolean.TRUE.equals(
        client
            .sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM information_schema.tables
                   WHERE table_schema = :schema AND table_name = :relation)
                """)
            .param("schema", schema)
            .param("relation", relation)
            .query(Boolean.class)
            .single());
  }

  /** 계약 뷰에 그 열이 있는가 — 앞선 표면 끝에 붙는 열은 뷰 실재로는 드러나지 않는다. */
  private static boolean viewColumnExists(JdbcClient client, String view, String column) {
    return Boolean.TRUE.equals(
        client
            .sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM information_schema.columns
                   WHERE table_schema = 'contract' AND table_name = :view AND column_name = :column)
                """)
            .param("view", view)
            .param("column", column)
            .query(Boolean.class)
            .single());
  }

  /** 함수 실재 확인 — 쓰기 계약은 뷰가 아니라 함수라 information_schema.tables에 잡히지 않는다. */
  private static boolean functionExists(JdbcClient client, String schema, String function) {
    return Boolean.TRUE.equals(
        client
            .sql(
                """
                SELECT EXISTS (
                  SELECT 1 FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                   WHERE n.nspname = :schema AND p.proname = :function)
                """)
            .param("schema", schema)
            .param("function", function)
            .query(Boolean.class)
            .single());
  }
}
