package com.yris.admin.crossdb;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.entity.AnimeJobProgressView;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.entity.EpisodePlotBasisView;
import com.yris.admin.crossdb.guidegen.entity.JobStatusView;
import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import com.yris.admin.crossdb.guidegen.entity.PromotionQueueView;
import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetView;
import com.yris.admin.crossdb.guidegen.entity.ReviewQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingView;
import com.yris.admin.crossdb.guidegen.entity.ViewVersionsView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.FactDetailRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.SubjectPageRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UnknownUseViewRow;
import com.yris.admin.crossdb.guidegen.repository.EpisodePlotBasisViewRepository;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository;
import com.yris.admin.crossdb.guidegen.repository.NameRevealChangeViewRepository;
import com.yris.admin.crossdb.guidegen.repository.NameRevealViewRepository;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.PromotionQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewCardTargetViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleAbsenceQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleMappingViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import com.yris.admin.dashboard.DashboardFixtures;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.job.GuideGenJobFixtures.JobDetail;
import com.yris.admin.overview.OverviewFixtures;
import com.yris.admin.publish.PublishFixtures;
import com.yris.admin.reveal.NameRevealFixtures;
import com.yris.admin.reveal.NameRevealFixtures.ChangeSeed;
import com.yris.admin.review.FactFixtures;
import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.review.ReviewFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 잡 발주가 새로 매핑한 계약 표면이 <strong>실제 행 위에서</strong> 읽히는가.
 *
 * <p>이 층의 실패는 대부분 부팅을 통과한다 — 컬럼 이름이 어긋나거나 배열·산출 컬럼의 타입 매핑이 틀려도 첫 조회에서야 드러나므로, 값이 든 행을 한 번 읽어 보는 것이
 * 유일한 확인 수단이다. 작품 등록이 세운 매핑 확인({@code CrossDatabaseJpaMappingIT})은 빈 뷰를 조회해 «쿼리가 성립하는가»까지 보므로, 값이
 * 실제로 실리는지는 여기서 본다.
 *
 * <p><strong>{@code @Id} 유일성 가정도 여기서 검사한다.</strong> 뷰에는 UNIQUE 제약을 걸 수 없어 DB가 아무것도 막아 주지 않고, 유일성이
 * 깨지면 1차 캐시가 서로 다른 행을 합쳐 결과만 조용히 틀어진다. 작품 메타 뷰는 <strong>대표 행과 회차 행이 함께 사는</strong> 표면이라 그 위험이 가정이
 * 아니라 실재이므로, 이 테스트는 «좁히지 않으면 실제로 중복이 있다»는 사실까지 함께 고정한다.
 */
@PostgresSpringBootTest
class ContractViewMappingIT {

  private static final long ANIME_ID = 21L;

  private static final String VIEW_TARGET_KEY =
      "{\"anime_id\": 21, \"boundary_n\": 1, \"lang\": \"ko\", \"block_type\": \"episode-summary\"}";

  @Autowired private AnimeMetaViewRepository animeMetaViewRepository;
  @Autowired private DeltaFactViewRepository deltaFactViewRepository;
  @Autowired private OnboardingRegistrationViewRepository registrationViewRepository;
  @Autowired private AnimeJobProgressViewRepository jobProgressViewRepository;
  @Autowired private ReviewQueueViewRepository reviewQueueViewRepository;
  @Autowired private JobStatusViewRepository jobStatusViewRepository;
  @Autowired private AdminActivityViewRepository adminActivityViewRepository;
  @Autowired private SubtitleMappingViewRepository subtitleMappingViewRepository;
  @Autowired private SubtitleAbsenceQueueViewRepository subtitleAbsenceQueueViewRepository;
  @Autowired private PromotionQueueViewRepository promotionQueueViewRepository;
  @Autowired private ViewVersionsViewRepository viewVersionsViewRepository;
  @Autowired private ReviewCardTargetViewRepository reviewCardTargetViewRepository;
  @Autowired private EpisodePlotBasisViewRepository episodePlotBasisViewRepository;
  @Autowired private NameRevealViewRepository nameRevealViewRepository;
  @Autowired private NameRevealChangeViewRepository nameRevealChangeViewRepository;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    guideGen().sql("DELETE FROM episode_plot_basis").update();
    OverviewFixtures.clear(guideGen());
    DashboardFixtures.clear(guideGen());
    PublishFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
    NameRevealFixtures.clear(guideGen());
  }

  /**
   * 좁히지 않은 작품 메타 뷰에는 같은 작품 식별자가 여러 번 실린다.
   *
   * <p>이것이 {@code anime_id}를 {@code @Id}로 쓰면서도 모든 조회에 «대표 행» 조건을 거는 이유다. 계약 문면은 뷰별 키를 선언하지 않으므로,
   * 좁힘을 지우는 변경이 있으면 여기서 먼저 빨개져야 한다.
   */
  @Test
  @DisplayName("작품 메타 뷰의 anime_id는 대표 행으로 좁혀야만 유일하다")
  void animeMetaIsUniqueOnlyAmongRepresentativeRows() {
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), ANIME_ID, "원피스", "ONE PIECE", null, null);
    GuideGenJobFixtures.insertEpisodeMeta(guideGen(), ANIME_ID, 1);
    GuideGenJobFixtures.insertEpisodeMeta(guideGen(), ANIME_ID, 2);

    assertThat(duplicateAnimeIds("SELECT anime_id FROM contract.v_anime_meta"))
        .as("회차 행까지 세면 중복이다 — 이 사실이 좁힘의 근거다")
        .containsExactly(ANIME_ID);
    assertThat(
            duplicateAnimeIds(
                "SELECT anime_id FROM contract.v_anime_meta WHERE episode_ordinal IS NULL"))
        .as("대표 행만 남기면 유일하다 — 리포지토리가 이 범위만 읽는다")
        .isEmpty();
  }

  /** 잡 진행·등록 설정 뷰도 좁힘 없이 유일하다 — 작품 단위로 묶인 표면이라 행이 곧 작품이다. */
  @Test
  @DisplayName("등록 설정·잡 진행 뷰의 anime_id는 그대로 유일하다")
  void registrationAndProgressAreUniqueByAnime() {
    GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
    GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 3);
    GuideGenJobFixtures.insertJob(guideGen(), ANIME_ID, "queued", 4, 13, null);

    assertThat(duplicateAnimeIds("SELECT anime_id FROM contract.v_onboarding_registration"))
        .isEmpty();
    assertThat(duplicateAnimeIds("SELECT anime_id FROM contract.v_anime_job_progress")).isEmpty();
  }

  @Test
  @DisplayName("작품 메타 대표 행이 제목 4축으로 읽힌다")
  void readsTitleAxesFromRepresentativeRow() {
    GuideGenJobFixtures.insertAnimeMeta(
        guideGen(), ANIME_ID, "원피스", "ONE PIECE", "One Piece", "ワンピース");
    GuideGenJobFixtures.insertEpisodeMeta(guideGen(), ANIME_ID, 1);

    AnimeMetaView meta =
        animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(ANIME_ID).orElseThrow();

    assertThat(meta.getEpisodeOrdinal()).as("대표 행의 표식은 회차 번호가 비어 있는 것이다").isNull();
    assertThat(meta.getTitleKo()).isEqualTo("원피스");
    assertThat(meta.getTitleRomaji()).isEqualTo("ONE PIECE");
    assertThat(meta.getTitleEnglish()).isEqualTo("One Piece");
    assertThat(meta.getTitleNative()).isEqualTo("ワンピース");
    assertThat(animeMetaViewRepository.findByEpisodeOrdinalIsNull()).hasSize(1);
  }

  /**
   * 이 슬라이스가 뷰 2종에 더한 컬럼이 값을 나르는가.
   *
   * <p>배열 컬럼(블록 선택)과 산출 컬럼(활성 잡 수·진행 총합)이 함께 있어, 매핑이 틀리면 «조회는 되는데 값이 비는» 형태로 나타난다.
   */
  @Test
  @DisplayName("가산 컬럼이 실제 행에서 읽힌다 — 결손 판정 재료와 진행 축")
  void readsColumnsAddedForJobLaunch() {
    GuideGenJobFixtures.insertRegistration(
        guideGen(), ANIME_ID, "onepiece.fandom.com", List.of("episode-summary", "timeline"), false);
    GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
    GuideGenJobFixtures.insertJob(guideGen(), ANIME_ID, "queued", 8, 17, null);

    OnboardingRegistrationView registration =
        registrationViewRepository.findById(ANIME_ID).orElseThrow();
    assertThat(registration.getWikiEntrypoint()).isEqualTo("onepiece.fandom.com");
    assertThat(registration.getBlockSelection()).containsExactly("episode-summary", "timeline");

    AnimeJobProgressView progress = jobProgressViewRepository.findById(ANIME_ID).orElseThrow();
    assertThat(progress.getActiveJobCount()).as("queued 잡 하나가 활성이다").isEqualTo(1);
    assertThat(progress.getProgressedThrough()).as("성공 잡의 실효 끝 최댓값이다").isEqualTo(7);
    assertThat(progress.getRequestedStartMin()).isEqualTo(1);
    assertThat(progress.getRequestedEndMax()).isEqualTo(17);
  }

  /**
   * 회차별 원천 뷰(SPEC-FDH-135-plot-basis-api) — 판정이 없는 회차도 원천 열이 비어 실리고, 통산 회차 순으로 읽힌다.
   *
   * <p>판정 유무가 섞인 행을 읽어 봐야 매핑이 NULL 열을 견디는지 드러난다 — 빈 뷰 조회로는 그 실패가 숨는다.
   */
  @Test
  @DisplayName("회차별 원천 뷰가 판정 있는·없는 회차를 통산 회차 순으로 읽는다")
  void readsEpisodePlotBasisRows() {
    PublishFixtures.insertEpisodeAxis(guideGen(), ANIME_ID, 2, 1, 2);
    PublishFixtures.insertEpisodeAxis(guideGen(), ANIME_ID, 1, 1, 1);
    guideGen()
        .sql(
            """
            INSERT INTO episode_plot_basis
                   (anime_id, episode_ordinal, basis, reason, wiki_english_chars, threshold_chars)
            VALUES (:animeId, 2, 'subtitle', 'thin_wiki_plot', 112, 1500)
            """)
        .param("animeId", ANIME_ID)
        .update();

    List<EpisodePlotBasisView> rows =
        episodePlotBasisViewRepository.findByAnimeIdOrderByEpisodeOrdinalAsc(ANIME_ID);

    assertThat(rows).extracting(EpisodePlotBasisView::getEpisodeOrdinal).containsExactly(1, 2);
    assertThat(rows.getFirst().getCollectionStatus()).isEqualTo("success");
    assertThat(rows.getFirst().getBasis()).isNull();
    assertThat(rows.getFirst().getWikiEnglishChars()).isNull();
    assertThat(rows.get(1).getBasis()).isEqualTo("subtitle");
    assertThat(rows.get(1).getReason()).isEqualTo("thin_wiki_plot");
    assertThat(rows.get(1).getWikiEnglishChars()).isEqualTo(112);
  }

  /** 블록 선택이 빈 등록도 읽힌다 — 빈 배열이 결손 판정의 한쪽이라 «없음»이 아니라 «비어 있음»으로 와야 한다. */
  @Test
  @DisplayName("빈 블록 선택은 빈 목록으로 읽힌다")
  void readsEmptyBlockSelection() {
    GuideGenJobFixtures.registerIncompleteAnime(guideGen(), ANIME_ID);

    OnboardingRegistrationView registration =
        registrationViewRepository.findById(ANIME_ID).orElseThrow();

    assertThat(registration.getWikiEntrypoint()).isNull();
    assertThat(registration.getBlockSelection()).isEmpty();
  }

  /**
   * 검수 작업대 뷰의 논리 키는 판이 쌓여도 유일하다.
   *
   * <p>이 뷰의 위험은 작품 메타 쪽과 반대 방향이다. 저기는 «좁히지 않으면 중복»이고, 여기는 <strong>판이 쌓이는 표면 위에 서 있는데도 활성 판 하나만
   * 실려야</strong> 한다 — 그 좁힘이 뷰 정의 안에 있어 소비자가 손댈 수 없다. 정의가 바뀌어 지나간 판까지 실리면 복합키가 서로 다른 행을 한 식별자 아래로
   * 합치고, 검수 대기 수는 <strong>판 수만큼 부풀어</strong> 오른다.
   */
  @Test
  @DisplayName("검수 작업대 뷰의 논리 키 4튜플은 판이 쌓여도 유일하다")
  void reviewQueueIsUniquePerLogicalKey() {
    DashboardFixtures.insertReviewView(
        guideGen(), ANIME_ID, 1, "ko", "episode-summary", DashboardFixtures.DRAFT);
    DashboardFixtures.insertReviewView(
        guideGen(), ANIME_ID, 1, "ko", "episode-summary", DashboardFixtures.VALIDATED);

    assertThat(countOf("SELECT 1 FROM materialized_view"))
        .as("판이 둘 쌓인 상태를 실제로 만들었는가 — 아니면 아래 단언이 공허하다")
        .isEqualTo(2);
    assertThat(duplicateLogicalKeys()).isEmpty();
    assertThat(countOf("SELECT 1 FROM contract.v_review_queue")).isEqualTo(1);
  }

  /** 매핑이 실효하는가 — 논리 키 넷과 상태 축이 값을 나르는지 실제 행으로 본다. */
  @Test
  @DisplayName("검수 작업대 뷰가 논리 키와 상태로 읽힌다")
  void readsReviewQueueRows() {
    DashboardFixtures.insertReviewView(
        guideGen(), ANIME_ID, 3, "ko", "timeline", DashboardFixtures.VALIDATED);

    List<ReviewQueueView> views = reviewQueueViewRepository.findByAnimeId(ANIME_ID);

    assertThat(views).hasSize(1);
    ReviewQueueView view = views.getFirst();
    assertThat(view.getAnimeId()).isEqualTo(ANIME_ID);
    assertThat(view.getBoundaryN()).isEqualTo(3);
    assertThat(view.getLang()).isEqualTo("ko");
    assertThat(view.getBlockType()).isEqualTo("timeline");
    assertThat(view.getStatus()).isEqualTo(DashboardFixtures.VALIDATED);
  }

  /**
   * 개요 탭이 새로 매핑한 표면 넷의 논리 키가 실제로 유일한가.
   *
   * <p>계약 문면은 뷰별 키를 선언하지 않으므로 {@code @Id}는 어드민 쪽 가정이다. 그 가정이 깨지면 1차 캐시가 서로 다른 행을 한 식별자 아래로 합쳐 결과만
   * 조용히 틀어지고, 어느 층에서도 예외가 나지 않는다 — 그래서 값이 든 상태를 만들어 놓고 중복을 직접 센다.
   *
   * <p>자막 매핑 표면은 <strong>두 갈래를 이어 붙인</strong> 표면이라 특히 확인할 값이 있다: 확정 대기 파일과 이미 붙은 파일이 같은 컬럼 자리에 함께
   * 실리는데, 두 갈래가 해소 여부로 갈리므로 같은 파일이 양쪽에 동시에 서지 않는다.
   */
  @Test
  @DisplayName("개요 탭 뷰 넷의 논리 키는 좁힘 없이 유일하다")
  void overviewViewsAreUniqueByLogicalKey() {
    UUID firstJob = UUID.randomUUID();
    UUID secondJob = UUID.randomUUID();
    insertJob(firstJob, "running", at(1));
    insertJob(secondJob, "succeeded", at(2));
    OverviewFixtures.insertOpenCommand(
        guideGen(), UUID.randomUUID(), ANIME_ID, "block_regen", VIEW_TARGET_KEY, at(1));
    OverviewFixtures.insertFulfilledCommand(
        guideGen(), UUID.randomUUID(), ANIME_ID, "block_regen", VIEW_TARGET_KEY, at(2));
    OverviewFixtures.insertUnresolvedSubtitleMapping(
        guideGen(), ANIME_ID, "subs", "ONE PIECE", "unresolved.srt");
    OverviewFixtures.insertAutoMappedSubtitle(
        guideGen(), ANIME_ID, "subs", "ONE PIECE", "mapped.srt", 1);
    OverviewFixtures.insertUnconfirmedAbsence(guideGen(), ANIME_ID, "subs", 5);
    OverviewFixtures.insertUnconfirmedAbsence(guideGen(), ANIME_ID, "subs", 6);

    assertThat(duplicateKeysOf("contract.v_job_status", "job_id")).isEmpty();
    assertThat(duplicateKeysOf("contract.v_admin_activity", "command_id")).isEmpty();
    assertThat(duplicateKeysOf("contract.v_subtitle_mapping", "anime_id, source, entry, file"))
        .isEmpty();
    assertThat(
            duplicateKeysOf(
                "contract.v_subtitle_absence_queue", "anime_id, source, episode_ordinal"))
        .isEmpty();
    assertThat(countOf("SELECT 1 FROM contract.v_subtitle_mapping"))
        .as("두 갈래가 실제로 함께 실린 상태인가 — 아니면 위 단언이 공허하다")
        .isEqualTo(2);
  }

  /**
   * 잡 상태 표면의 가산 컬럼이 값을 나르는가.
   *
   * <p>산출 컬럼(단계 사전)과 표식 컬럼(공집합)이 함께 있어, 매핑이 틀리면 «조회는 되는데 값이 비는» 형태로 나타난다.
   */
  @Test
  @DisplayName("잡 상태 뷰가 단계 사전·구간 표식·취소 스탬프로 읽힌다")
  void readsJobStatusRows() {
    UUID jobId = UUID.randomUUID();
    GuideGenJobFixtures.insertDetailedJob(
        guideGen(),
        jobId,
        ANIME_ID,
        new JobDetail(
            "incremental",
            "running",
            null,
            null,
            true,
            null,
            null,
            null,
            "run-1",
            null,
            at(3),
            "admin-example",
            at(1)));

    List<JobStatusView> jobs =
        jobStatusViewRepository.findByAnimeIdOrderByQueuedAtDescJobIdDesc(ANIME_ID);

    assertThat(jobs).hasSize(1);
    JobStatusView job = jobs.getFirst();
    assertThat(job.getJobId()).isEqualTo(jobId);
    assertThat(job.getJobType()).isEqualTo("incremental");
    assertThat(job.getStatus()).isEqualTo("running");
    assertThat(job.isRequestedIsEmpty()).as("구간을 말하지 않는 잡이라는 표식").isTrue();
    assertThat(job.getEffectiveIsEmpty()).as("아직 끝나지 않은 잡은 실효 표식이 비어 있다").isNull();
    assertThat(job.getStageStates()).as("단계 사전은 원문 그대로 온다").contains("materialize");
    assertThat(job.getTraceId()).isEqualTo("run-1");
    assertThat(job.getCancelRequestedBy()).isEqualTo("admin-example");
    assertThat(job.getCancelRequestedAt()).isNotNull();
  }

  /** 명령 표면의 산출 상태가 갈래를 값 하나로 접어 오는가. */
  @Test
  @DisplayName("명령 뷰가 대상 키 원문과 산출 상태로 읽힌다")
  void readsAdminActivityRows() {
    UUID openCommand = UUID.randomUUID();
    UUID fulfilledCommand = UUID.randomUUID();
    OverviewFixtures.insertOpenCommand(
        guideGen(), openCommand, ANIME_ID, "block_regen", VIEW_TARGET_KEY, at(1));
    OverviewFixtures.insertFulfilledCommand(
        guideGen(), fulfilledCommand, ANIME_ID, "glossary_correct", VIEW_TARGET_KEY, at(2));

    AdminActivityView open = adminActivityViewRepository.findById(openCommand).orElseThrow();
    assertThat(open.getActivityState()).isEqualTo(AdminActivityView.STATE_OPEN);
    assertThat(open.getCommandType()).isEqualTo("block_regen");
    assertThat(open.getTargetKey()).contains("boundary_n");
    assertThat(open.getCreatedAt()).isNotNull();

    assertThat(
            adminActivityViewRepository.findById(fulfilledCommand).orElseThrow().getActivityState())
        .isEqualTo(AdminActivityView.STATE_FULFILLED);
  }

  /**
   * 자막 축 두 표면이 차단 신호의 재료를 실제로 나르는가.
   *
   * <p>부재 확인 표면의 확정 열이 항상 거짓이라는 계약 문면도 여기서 고정한다 — 조건 없이 세는 판단이 그 사실 위에 서 있다.
   */
  @Test
  @DisplayName("자막 매핑·부재 뷰가 갈래 축과 확정 표식으로 읽힌다")
  void readsSubtitleRows() {
    OverviewFixtures.insertUnresolvedSubtitleMapping(
        guideGen(), ANIME_ID, "subs", "ONE PIECE", "unresolved.srt");
    OverviewFixtures.insertAutoMappedSubtitle(
        guideGen(), ANIME_ID, "subs", "ONE PIECE", "mapped.srt", 1);
    OverviewFixtures.insertUnconfirmedAbsence(guideGen(), ANIME_ID, "subs", 5);

    List<SubtitleMappingView> mappings = subtitleMappingViewRepository.findByAnimeId(ANIME_ID);
    assertThat(mappings).hasSize(2);
    assertThat(mappings)
        .extracting(SubtitleMappingView::getMappingState)
        .containsExactlyInAnyOrder("review_required", "auto_mapped");
    assertThat(
            subtitleMappingViewRepository.countByAnimeIdAndMappingState(
                ANIME_ID, "review_required"))
        .as("미해소 갈래만 차단 신호로 센다")
        .isEqualTo(1);

    List<SubtitleAbsenceQueueView> absences =
        subtitleAbsenceQueueViewRepository.findByAnimeId(ANIME_ID);
    assertThat(absences).hasSize(1);
    assertThat(absences.getFirst().getEpisodeOrdinal()).isEqualTo(5);
    assertThat(absences.getFirst().isConfirmed()).as("이 표면의 모수는 미확정분뿐이다").isFalse();
    assertThat(subtitleAbsenceQueueViewRepository.countByAnimeId(ANIME_ID)).isEqualTo(1);
  }

  private void insertJob(UUID jobId, String status, OffsetDateTime queuedAt) {
    GuideGenJobFixtures.insertDetailedJob(
        guideGen(),
        jobId,
        ANIME_ID,
        new JobDetail(
            "onboarding", status, 1, 3, false, null, null, null, null, null, null, null, queuedAt));
  }

  private static OffsetDateTime at(int hourOffset) {
    return OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC).plusHours(hourOffset);
  }

  /** 논리 키가 겹치는 행이 있는가 — 있으면 목록이 그 키를 지목할 때 어느 행을 말하는지 정해지지 않는다. */
  /**
   * 작품 게시가 새로 매핑한 두 표면의 <strong>키 모양이 서로 다르다</strong>는 사실을 고정한다.
   *
   * <p>승격 큐는 활성 판 포인터를 통과해 만들어지므로 뷰 4튜플에 실리는 행이 하나다. 판 목록은 반대로 <strong>그 뷰가 지나온 판을 전부</strong> 싣는다
   * — 그래서 4튜플만으로는 중복이고, 판 번호를 키에 넣어야 유일해진다.
   *
   * <p>두 방향을 한 테스트에서 보는 이유는 그 차이가 곧 두 엔티티의 {@code @IdClass}가 다른 이유이기 때문이다. 키를 잘못 좁히면 1차 캐시가 서로 다른
   * 판을 한 식별자 아래로 합쳐 결과만 조용히 틀어진다.
   */
  @Test
  @DisplayName("승격 큐는 4튜플로 유일하고 판 목록은 판 번호까지 넣어야 유일하다")
  void publishViewsHaveDifferentKeyShapes() {
    PublishFixtures.insertApproved(guideGen(), ANIME_ID, 1, "ko", "episode-summary");
    PublishFixtures.insertView(
        guideGen(),
        ANIME_ID,
        1,
        "ko",
        "episode-summary",
        PublishFixtures.APPROVED,
        PublishFixtures.DEFAULT_PAYLOAD,
        null,
        null);

    assertThat(countOf("SELECT 1 FROM materialized_view"))
        .as("판이 둘 쌓인 상태를 실제로 만들었는가 — 아니면 아래 단언이 공허하다")
        .isEqualTo(2);
    assertThat(
            duplicateKeysOf("contract.v_promotion_queue", "anime_id, boundary_n, lang, block_type"))
        .as("승격 큐는 활성 판만 실어 4튜플로 유일하다")
        .isEmpty();
    assertThat(
            duplicateKeysOf("contract.v_view_versions", "anime_id, boundary_n, lang, block_type"))
        .as("판 목록은 4튜플로 좁히면 중복이다 — 그래서 판 번호가 키에 든다")
        .isNotEmpty();
    assertThat(
            duplicateKeysOf(
                "contract.v_view_versions", "anime_id, boundary_n, lang, block_type, version"))
        .isEmpty();
  }

  /** 매핑이 실효하는가 — 게시 실행과 대조 모달이 읽는 칸들이 실제 행에서 값을 나르는지 본다. */
  @Test
  @DisplayName("승격 큐와 판 목록이 본문·판 축까지 읽힌다")
  void readsPublishViewRows() {
    PublishFixtures.insertView(
        guideGen(),
        ANIME_ID,
        1,
        "ko",
        "clue-board",
        PublishFixtures.APPROVED,
        "{\"view\": {\"note\": \"본문\"}}",
        null,
        null);

    PromotionQueueView queued =
        promotionQueueViewRepository.findByAnimeIdAndBoundaryN(ANIME_ID, 1).getFirst();
    assertThat(queued.getLang()).isEqualTo("ko");
    assertThat(queued.getBlockType()).isEqualTo("clue-board");
    assertThat(queued.getPayload()).contains("본문");
    assertThat(queued.getApprovedAt()).isNotNull();

    ViewVersionsView active =
        viewVersionsViewRepository
            .findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndActiveIsTrue(
                ANIME_ID, 1, "ko", "clue-board")
            .orElseThrow();
    assertThat(active.getVersion()).isEqualTo(1);
    assertThat(active.isActive()).isTrue();
    assertThat(active.getStatus()).isEqualTo(PublishFixtures.APPROVED);
    assertThat(active.getVersionPublishedAt()).as("한 번도 나간 적 없는 판").isNull();
    assertThat(active.getPayload()).contains("본문");
  }

  /**
   * 블록 검수가 새로 매핑한 카드 지목 표면 — 논리 키는 뷰 4튜플에 카드 경로를 더한 다섯 값이다.
   *
   * <p>한 뷰에 카드가 여럿이라 4튜플만으로는 중복이고, 카드 경로가 그 안에서 한 장을 고른다. 판이 쌓여도 활성 판만 실리므로 판 번호는 키에 없다 — 그 두 사실을
   * 실제 행으로 고정한다. 배열 컬럼(고칠 필드)이 값을 나르는지도 함께 본다.
   */
  @Test
  @DisplayName("카드 지목 뷰는 4튜플만으로는 중복이고 카드 경로까지 넣어야 유일하다")
  void cardTargetsAreUniqueByViewPath() {
    String cards =
        "[{\"view_path\": \"characters.0\", \"fold_key\": \"k0\", \"fact_path\": \"\","
            + " \"editable_fields\": [\"description\"]},"
            + " {\"view_path\": \"characters.1\", \"fold_key\": \"k1\", \"fact_path\": \"\","
            + " \"editable_fields\": []}]";
    ReviewFixtures.view(ANIME_ID, 1, "ko", "character-graph").cardTargets(cards).insert(guideGen());
    ReviewFixtures.view(ANIME_ID, 1, "ko", "character-graph").cardTargets(cards).insert(guideGen());

    assertThat(countOf("SELECT 1 FROM materialized_view"))
        .as("판이 둘 쌓인 상태를 실제로 만들었는가 — 아니면 아래 단언이 공허하다")
        .isEqualTo(2);
    assertThat(
            duplicateKeysOf(
                "contract.v_review_card_target", "anime_id, boundary_n, lang, block_type"))
        .as("4튜플로 좁히면 중복이다 — 그래서 카드 경로가 키에 든다")
        .isNotEmpty();
    assertThat(
            duplicateKeysOf(
                "contract.v_review_card_target",
                "anime_id, boundary_n, lang, block_type, view_path"))
        .isEmpty();

    List<ReviewCardTargetView> targets =
        reviewCardTargetViewRepository
            .findByAnimeIdAndBoundaryNAndLangAndBlockTypeOrderByViewPathAsc(
                ANIME_ID, 1, "ko", "character-graph");
    assertThat(targets).hasSize(2);
    assertThat(targets.getFirst().getViewPath()).isEqualTo("characters.0");
    assertThat(targets.getFirst().getEditableFields()).containsExactly("description");
    assertThat(targets.getFirst().getFoldKey()).isEqualTo("k0");
    assertThat(targets.getFirst().getFactPath()).isEmpty();
    assertThat(targets.getFirst().getEpisodeOrdinal()).as("회차가 없는 대응은 null로 읽힌다").isNull();
    assertThat(targets.getLast().getEditableFields()).isEmpty();
  }

  @Test
  @DisplayName("사실 목록 표면 — 사실은 다섯 좌표로 유일하고 필드 규칙·기록은 제 키로 유일하며 투영이 실제 행을 읽는다")
  void factListSurfacesMapOnRealRows() {
    FactFixtures.insertActiveFacts(
        guideGen(),
        ANIME_ID,
        2,
        "timeline",
        List.of(
            Fact.of("21:timeline:dup", "{\"timeline\": [{\"title\": \"A\"}]}"),
            Fact.of("21:timeline:dup", "{\"timeline\": [{\"title\": \"B\"}]}")));
    ReviewFixtures.view(ANIME_ID, 3, "en", "timeline")
        .cardTargets(
            "[{\"view_path\": \"timeline.0\", \"fold_key\": \"21:timeline:dup\","
                + " \"fact_path\": \"timeline.0\", \"episode_ordinal\": 2, \"editable_fields\": []}]")
        .insert(guideGen());
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 3, "en", "timeline");
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 3, "ko", "timeline");

    assertThat(
            duplicateKeysOf("contract.v_delta_fact", "anime_id, episode_ordinal, block, fold_key"))
        .as("같은 키 둘은 네 좌표로는 겹친다 — 그래서 순번이 식별에 든다")
        .isNotEmpty();
    assertThat(
            duplicateKeysOf(
                "contract.v_delta_fact",
                "anime_id, episode_ordinal, block, fold_key, fact_ordinal"))
        .isEmpty();
    assertThat(duplicateKeysOf("contract.v_delta_field_rule", "block_type, item_path, field"))
        .isEmpty();
    assertThat(
            duplicateKeysOf(
                "contract.v_view_rebuild_pending", "anime_id, boundary_n, lang, block_type"))
        .isEmpty();

    List<SubjectPageRow> page =
        deltaFactViewRepository.findSubjectPage(
            ANIME_ID, null, null, null, null, "{\"timeline\"}", null, null, null, null, 10);
    assertThat(page)
        .as("같은 키 둘은 대상 하나로 묶인다")
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getBlock()).isEqualTo("timeline");
              assertThat(row.getCanonicalFoldKey()).isEqualTo("21:timeline:dup");
              assertThat(row.getRiskTier()).isEqualTo(1);
              assertThat(row.getFirstEpisode()).isEqualTo(2);
              assertThat(row.getSubjectLabel()).isEqualTo("A");
              assertThat(row.getFoldKeys()).isEqualTo("[\"21:timeline:dup\"]");
            });
    assertThat(deltaFactViewRepository.countReadOnlyFacts(ANIME_ID, null, null, null)).isZero();
    List<FactDetailRow> details =
        deltaFactViewRepository.findFactDetails(
            ANIME_ID,
            "{\"21:timeline:dup\"}",
            "{\"timeline\"}",
            "{\"21:timeline:dup\"}",
            null,
            null,
            null);
    assertThat(details).extracting(FactDetailRow::getFactOrdinal).containsExactlyInAnyOrder(1, 2);
    assertThat(details).allMatch(row -> row.getRiskState().equals("not_scored"));
    assertThat(deltaFactViewRepository.findAll()).hasSizeGreaterThan(50);
    assertThat(
            deltaFactViewRepository.findByBlockType("character-graph").stream()
                .filter(rule -> rule.getField().equals("lineTag"))
                .findFirst()
                .orElseThrow()
                .getAllowedValues())
        .containsExactly("Affinity", "Hostility", "Neutral", "Mixed");
    List<UnknownUseViewRow> unknown = deltaFactViewRepository.findUnknownUseViews(ANIME_ID);
    assertThat(unknown)
        .as("출처 미기록 사용처 행은 사실 좌표가 비어도 뷰 좌표로 읽힌다")
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getViewBlockType()).isEqualTo("timeline");
              assertThat(row.getBoundaryN()).isEqualTo(3);
            });
    assertThat(deltaFactViewRepository.findUnknownUseViewsInBlocks(ANIME_ID, "{\"timeline\"}"))
        .hasSize(1);
    assertThat(deltaFactViewRepository.findUnknownUseViewsInBlocks(ANIME_ID, "{\"clue-board\"}"))
        .as("쪽 대상 블록 밖의 출처 미기록 뷰는 읽지 않는다")
        .isEmpty();
    assertThat(deltaFactViewRepository.findRebuildPendingFlags(ANIME_ID, 3))
        .hasSize(2)
        .allSatisfy(
            row -> {
              assertThat(row.getRecordedAt()).isNotNull();
              assertThat(row.getOrigin()).isEqualTo("fact");
            });
    assertThat(deltaFactViewRepository.summarizeRebuildPending(ANIME_ID).getTotal()).isEqualTo(2);
  }

  @Test
  @DisplayName("공개 회차 표면 — 이름 줄은 (작품, 이름 키)로 유일하고 묶음·줄·기록·다시 볼 뷰 투영이 실제 행을 읽는다")
  void nameRevealSurfacesMapOnRealRows() {
    NameRevealFixtures.policy(ANIME_ID, "Nami")
        .surfaces("Nami", "나미")
        .revealStart(3)
        .group("Nami", "subtitle")
        .insert(guideGen());
    NameRevealFixtures.insertChange(
        guideGen(),
        new ChangeSeed(
            ANIME_ID,
            "Nami",
            "Nami",
            "pin_released",
            1,
            3,
            "manual",
            "subtitle",
            List.of("Nami-san"),
            "pipeline",
            null,
            UUID.randomUUID().toString(),
            OffsetDateTime.of(2026, 10, 21, 0, 0, 0, 0, ZoneOffset.UTC)));
    ReviewFixtures.view(ANIME_ID, 2, "en", "timeline")
        .masking(1, List.of("Nami"))
        .adminEdited()
        .insert(guideGen());
    ReviewFixtures.view(ANIME_ID, 2, "en", "timeline").insert(guideGen());
    guideGen()
        .sql(
            "UPDATE materialized_view_active SET active_version = 1"
                + " WHERE anime_id = :animeId AND boundary_n = 2")
        .param("animeId", ANIME_ID)
        .update();
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 2, "en", "timeline", "Nami", true);
    NameRevealFixtures.insertRevealHold(guideGen(), ANIME_ID, 2, "en", "timeline", "Zoro", 1);

    assertThat(duplicateKeysOf("contract.v_name_reveal", "anime_id, name_key")).isEmpty();
    assertThat(nameRevealViewRepository.findGroupPage(ANIME_ID, "{person}", "%", 20, 0))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getGroupKey()).isEqualTo("Nami");
              assertThat(row.getSurfaceCount()).isEqualTo(2);
              assertThat(row.getMaskedCount()).isEqualTo(1);
              assertThat(row.getRevealStart()).isEqualTo(3);
              assertThat(row.getRecheckSurfaces()).isEqualTo("[\"Nami-san\"]");
              assertThat(row.getMaskPending()).isTrue();
            });
    assertThat(
            nameRevealViewRepository
                .countGroupsByKind(ANIME_ID, "{person}", "{ability,battle}", "%")
                .getPerson())
        .isEqualTo(1);
    assertThat(nameRevealViewRepository.findGroup(ANIME_ID, "Nami")).isPresent();
    assertThat(nameRevealViewRepository.findGroupRows(ANIME_ID, "Nami"))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getSurfaces()).isEqualTo("[\"Nami\",\"나미\"]");
              assertThat(row.getRole()).isEqualTo("subtitle");
              assertThat(row.getRecheckReleasedRevealStart()).isEqualTo(1);
            });
    assertThat(
            nameRevealChangeViewRepository
                .findChangePage(ANIME_ID, PageRequest.of(0, 20))
                .getContent())
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getAddedSurfaces()).isEqualTo("[\"Nami-san\"]");
              assertThat(row.getJobId()).isNotNull();
              assertThat(row.getSurface()).isEqualTo("Nami");
            });
    assertThat(deltaFactViewRepository.findRebuildPendingFlag(ANIME_ID, 2, "en", "timeline"))
        .hasValueSatisfying(
            row -> {
              assertThat(row.getOrigin()).isEqualTo("reveal");
              assertThat(row.getAdminEdited()).as("대표 판(1)이 사람 수정본").isTrue();
            });
    assertThat(deltaFactViewRepository.findNameRevealHolds(ANIME_ID, 2))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getLang()).isEqualTo("en");
              assertThat(row.getBlockType()).isEqualTo("timeline");
              assertThat(row.getHeldVersion()).isEqualTo(1);
              assertThat(row.getActiveVersion()).isEqualTo(1);
              assertThat(row.getAdminEdited()).isTrue();
            });
    assertThat(deltaFactViewRepository.findNameRevealHoldsOfView(ANIME_ID, 2, "en", "timeline"))
        .hasSize(1);
    assertThat(deltaFactViewRepository.findNameRevealHoldsOfView(ANIME_ID, 2, "ko", "timeline"))
        .isEmpty();
  }

  private List<Long> duplicateKeysOf(String relation, String keyColumns) {
    return guideGen()
        .sql(
            """
            SELECT count(*)::bigint FROM %s
             GROUP BY %s HAVING count(*) > 1
            """
                .formatted(relation, keyColumns))
        .query(Long.class)
        .list();
  }

  private List<Long> duplicateLogicalKeys() {
    return guideGen()
        .sql(
            """
            SELECT anime_id FROM contract.v_review_queue
             GROUP BY anime_id, boundary_n, lang, block_type HAVING count(*) > 1
            """)
        .query(Long.class)
        .list();
  }

  private int countOf(String source) {
    return guideGen()
        .sql("SELECT count(*)::int FROM (%s) counted".formatted(source))
        .query(Integer.class)
        .single();
  }

  private List<Long> duplicateAnimeIds(String source) {
    return guideGen()
        .sql(
            """
            SELECT anime_id FROM (%s) sampled
             GROUP BY anime_id HAVING count(*) > 1
            """
                .formatted(source))
        .query(Long.class)
        .list();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
