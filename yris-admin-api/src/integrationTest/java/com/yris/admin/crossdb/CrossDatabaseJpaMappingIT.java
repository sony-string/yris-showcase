package com.yris.admin.crossdb;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.AnimeBlockLayout;
import com.yris.admin.crossdb.core.entity.AnimeBlockLayoutItem;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.entity.BlockType;
import com.yris.admin.crossdb.core.entity.Credential;
import com.yris.admin.crossdb.core.entity.EpisodeBlockOverride;
import com.yris.admin.crossdb.core.entity.EpisodeBlockOverrideItem;
import com.yris.admin.crossdb.core.entity.NicknameAiReview;
import com.yris.admin.crossdb.core.entity.NicknameReviewStatus;
import com.yris.admin.crossdb.core.entity.NicknameReviewVia;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.entity.User;
import com.yris.admin.crossdb.core.entity.UserEmail;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutItemRepository;
import com.yris.admin.crossdb.core.repository.AnimeBlockLayoutRepository;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideItemRepository;
import com.yris.admin.crossdb.core.repository.EpisodeBlockOverrideRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository.NicknameReviewRow;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 크로스 DB JPA 층이 <strong>실제로 도는지</strong> 확인한다 — 배선 PR의 자기 검증.
 *
 * <p>{@code CrossDatabaseWiringIT}가 보는 것은 "어디에 붙었나"이고, 여기서 보는 것은 "그 위에서 매핑이 성립하나"다. 이 층의 실패는 대부분
 * <strong>부팅을 통과한다</strong>: 엔티티가 엉뚱한 EMF에 잡히거나 컬럼 이름이 어긋나도 첫 조회에서야 터지므로, 한 번 읽고 써 보는 것이 유일한 확인
 * 수단이다({@code cross-database.md} §5-2-2).
 *
 * <p>쓰기 경계는 반드시 이름 있는 매니저를 탄다 — {@code coreTransactionManager}. 이름을 생략하면 primary({@code
 * yris_admin})에 붙어 <strong>예외 없이 롤백 경계만 틀어진다</strong>(§4-1). 여기서는 {@code TransactionTemplate}에 그
 * 매니저를 직접 물려 같은 규율을 지킨다. 테스트 관리 트랜잭션(롤백)을 쓰지 않는 것은 <strong>커밋된 뒤의 DB 문면</strong>을 별도 커넥션으로 확인해야 하기
 * 때문이다.
 */
@PostgresSpringBootTest
class CrossDatabaseJpaMappingIT {

  @Autowired private AnimeRepository animeRepository;
  @Autowired private TranslationRepository translationRepository;
  @Autowired private AnimeBlockLayoutRepository animeBlockLayoutRepository;
  @Autowired private AnimeBlockLayoutItemRepository animeBlockLayoutItemRepository;
  @Autowired private EpisodeBlockOverrideRepository episodeBlockOverrideRepository;
  @Autowired private EpisodeBlockOverrideItemRepository episodeBlockOverrideItemRepository;
  @Autowired private OnboardingRegistrationViewRepository registrationViewRepository;
  @Autowired private AnimeJobProgressViewRepository jobProgressViewRepository;
  @Autowired private UserProfileRepository userProfileRepository;
  @Autowired private NicknameAiReviewRepository nicknameAiReviewRepository;

  @Autowired
  @Qualifier("coreEntityManagerFactory")
  private EntityManagerFactory coreEntityManagerFactory;

  @Autowired
  @Qualifier("coreTransactionManager")
  private PlatformTransactionManager coreTransactionManager;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  /** 커밋해 두고 확인하므로 롤백이 닿지 않는다 — 남은 행은 직접 치운다. */
  @AfterEach
  void clearCoreDatabase() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  /**
   * 최소 레코드가 실제로 들어가고, 다시 읽히고, DB에 계약대로 적힌다.
   *
   * <p>{@code cover_asset_key}가 비어 있는 것이 이 테스트의 핵심이다 — 그 컬럼은 원래 {@code NOT NULL}이라 이 INSERT 자체가
   * 실패했고, {@code yris-core-api} V9가 제약을 풀면서 비로소 표현 가능해졌다. 제약이 되돌아오면 여기서 먼저 빨개진다.
   *
   * <p>게시 상태를 <strong>원문 문자열로도</strong> 확인하는 이유: {@code anime.publish_status}는 CHECK 없는 {@code
   * TEXT}라 대문자로 적혀도 DB가 받아 준다. 그리고 JPA로 되읽으면 같은 enum이 그대로 돌아와 <strong>왕복만으로는 어긋남이 드러나지 않는다</strong>
   * — 값 도메인({@code opened|closed} 소문자)은 core-api와의 계약이므로 문자열을 직접 본다.
   */
  @Test
  @DisplayName("yris_core — 식별자만 든 최소 레코드를 넣고 다시 읽는다")
  void writesAndReadsMinimalAnimeRecord() {
    Long animeId =
        new TransactionTemplate(coreTransactionManager)
            .execute(
                status -> {
                  Translation title = translationRepository.save(Translation.empty());
                  return animeRepository.save(Anime.minimal(title.getId())).getId();
                });

    assertThat(animeId).as("작품 식별자는 core INSERT가 발급한다").isNotNull();

    Anime saved = animeRepository.findById(animeId).orElseThrow();
    assertThat(saved.getCoverAssetKey()).as("등록 시점에 커버는 없다 — NULL이 정상 상태다").isNull();
    assertThat(saved.getGenreCode()).isNull();
    assertThat(saved.getTotalEpisodes()).isNull();
    assertThat(saved.getPublishStatus()).isEqualTo(AnimePublishStatus.closed);

    Translation title = translationRepository.findById(saved.getTitleTranslationId()).orElseThrow();
    assertThat(title.getKoText()).as("어드민은 제목을 저장하지 않는다").isNull();
    assertThat(title.getEnText()).isNull();

    String storedStatus =
        JdbcClient.create(coreDataSource)
            .sql("SELECT publish_status FROM anime WHERE id = :id")
            .param("id", animeId)
            .query(String.class)
            .single();
    assertThat(storedStatus).as("값 도메인은 소문자다 — core-api가 같은 문자열을 읽는다").isEqualTo("closed");
  }

  /**
   * 계약 뷰가 <strong>매핑된 컬럼 그대로</strong> 읽힌다.
   *
   * <p>뷰가 비어 있어도 값이 있다 — 조회가 성립한다는 것 자체가 컬럼 이름·타입·스키마 지정이 맞다는 뜻이고, 어긋나면 매핑 예외로 터진다. 어드민이 {@code
   * yris_guide_gen}을 읽는 유일한 경로라 이 확인이 없으면 첫 실사용에서야 드러난다.
   */
  @Test
  @DisplayName("yris_guide_gen — 계약 뷰 2종이 매핑된 컬럼으로 읽힌다")
  void readsContractViewsThroughMappedEntities() {
    assertThat(registrationViewRepository.findByWithdrawnFalse()).isNotNull();
    assertThat(registrationViewRepository.findAllAnimeIds()).isNotNull();
    assertThat(jobProgressViewRepository.findAll()).isNotNull();
  }

  /**
   * {@code @Id} 가정 — 뷰의 {@code anime_id}가 유일한가(SPEC-FDH-135-anime-write 케이스 31).
   *
   * <p><strong>뷰에는 UNIQUE 제약을 걸 수 없다.</strong> 계약 문서가 {@code anime_id}를 "이 표의 유일 키"로 서술할 뿐이라 DB는
   * 아무것도 막아 주지 않고, 유일성이 깨지면 1차 캐시가 서로 다른 행을 합쳐 <strong>결과만 조용히 틀어진다</strong>({@code
   * cross-database.md} 🔴 미결 1). 그래서 그 가정을 실제 DB에 물어보는 자리를 둔다.
   */
  @Test
  @DisplayName("계약 뷰의 anime_id는 유일하다 — @Id 가정의 유일한 방어")
  void contractViewsHaveUniqueAnimeId() {
    assertThat(duplicateAnimeIds("v_onboarding_registration")).isEmpty();
    assertThat(duplicateAnimeIds("v_anime_job_progress")).isEmpty();
  }

  /**
   * 작품 기본 노출 구성이 매핑된 컬럼으로 오가고, 블록 종류가 계약 문자열로 저장된다.
   *
   * <p><strong>열거 왕복만으로는 어긋남이 드러나지 않는다</strong> — 블록 종류는 열거로 나갔다 열거로 돌아오므로 변환기가 엉뚱한 문자열을 쓰고 있어도 같은
   * 값이 되읽힌다. 그 문자열은 파이프라인 계약 뷰가 블록을 가리키는 값과 맞물리므로 저장된 원문을 직접 본다.
   *
   * <p>반영 시각을 단언하는 것도 같은 이유다. 애플리케이션은 그 값을 INSERT에 싣지 않고 데이터베이스 기본값에 맡기는데, 매핑이 어긋나면 NULL이 실려 나가
   * {@code NOT NULL} 위반으로 터지거나 값이 비어 돌아온다.
   */
  @Test
  @DisplayName("yris_core — 작품 기본 노출 구성을 넣고 다시 읽는다")
  void writesAndReadsAnimeBlockLayout() {
    long animeId = insertMinimalAnime();

    long layoutId = publishAnimeLayout(animeId, BlockType.CLUE_BOARD, BlockType.CHARACTER_GRAPH);

    AnimeBlockLayout saved = animeBlockLayoutRepository.findByAnimeId(animeId).orElseThrow();
    assertThat(saved.getId()).isEqualTo(layoutId);
    assertThat(saved.getUpdatedAt()).as("반영 시각의 원천은 데이터베이스 기본값이다").isNotNull();

    assertThat(animeBlockLayoutItemRepository.findByLayoutIdOrderByDisplayOrder(layoutId))
        .extracting(AnimeBlockLayoutItem::getBlockType)
        .containsExactly(BlockType.CLUE_BOARD, BlockType.CHARACTER_GRAPH);

    assertThat(storedBlockTypes("anime_block_layout_item", "layout_id", layoutId))
        .as("계약 문자열 그대로 저장된다 — 파이프라인 계약 뷰가 같은 값으로 블록을 가리킨다")
        .containsExactly("clue-board", "character-graph");
  }

  /**
   * 반영은 전량 교체다 — 그 층의 항목을 전부 지운 뒤 요청 항목을 넣는다.
   *
   * <p><strong>순서를 뒤집는 것이 이 테스트의 핵심이다.</strong> 삭제가 삽입보다 먼저 나가지 않으면 옛 항목과 새 항목이 같은 블록·같은 자리를 다퉈 유일
   * 제약에 걸린다. 파생 삭제로 바꾸면 여기서 먼저 빨개진다 — Hibernate가 한 flush 안에서 삽입을 삭제보다 먼저 내보내기 때문이다.
   */
  @Test
  @DisplayName("전량 교체로 순서를 뒤집어도 유일 제약에 걸리지 않는다")
  void republishReplacesEveryItem() {
    long animeId = insertMinimalAnime();
    long layoutId = publishAnimeLayout(animeId, BlockType.CLUE_BOARD, BlockType.CHARACTER_GRAPH);

    new TransactionTemplate(coreTransactionManager)
        .executeWithoutResult(
            status -> {
              animeBlockLayoutItemRepository.deleteAllByLayoutId(layoutId);
              animeBlockLayoutItemRepository.saveAll(
                  List.of(
                      AnimeBlockLayoutItem.of(layoutId, BlockType.CHARACTER_GRAPH, 1),
                      AnimeBlockLayoutItem.of(layoutId, BlockType.CLUE_BOARD, 2)));
            });

    assertThat(storedBlockTypes("anime_block_layout_item", "layout_id", layoutId))
        .as("남는 것은 마지막 반영본뿐이다 — 옛 항목이 함께 남지 않는다")
        .containsExactly("character-graph", "clue-board");
  }

  /**
   * 회차 예외 구성도 같은 규율로 오간다.
   *
   * <p>회차 층은 작품 층과 다른 표·다른 컬럼 이름을 쓰는 별개의 선언이라, 작품 층이 맞다고 이쪽이 맞다는 보장이 없다. 상속 복귀(구성 행 삭제)까지 함께 보는 이유는
   * 항목이 연쇄로 사라지는 것이 데이터베이스 몫이기 때문이다 — 애플리케이션은 항목을 지우지 않는다.
   */
  @Test
  @DisplayName("yris_core — 회차 예외 노출 구성을 넣고, 상속으로 되돌린다")
  void writesEpisodeOverrideAndRevertsToInheritance() {
    long animeId = insertMinimalAnime();
    long episodeId = insertEpisode(animeId);

    long overrideId =
        new TransactionTemplate(coreTransactionManager)
            .execute(
                status -> {
                  EpisodeBlockOverride override =
                      episodeBlockOverrideRepository.save(EpisodeBlockOverride.of(episodeId));
                  episodeBlockOverrideItemRepository.save(
                      EpisodeBlockOverrideItem.of(override.getId(), BlockType.TIMELINE, 1));
                  return override.getId();
                });

    assertThat(episodeBlockOverrideRepository.findByEpisodeId(episodeId)).isPresent();
    assertThat(storedBlockTypes("episode_block_override_item", "override_id", overrideId))
        .containsExactly("timeline");

    new TransactionTemplate(coreTransactionManager)
        .executeWithoutResult(
            status -> episodeBlockOverrideRepository.deleteByEpisodeId(episodeId));

    assertThat(episodeBlockOverrideRepository.findByEpisodeId(episodeId))
        .as("구성 행이 사라지면 그 회차는 작품 기본을 따른다")
        .isEmpty();
    assertThat(storedBlockTypes("episode_block_override_item", "override_id", overrideId))
        .as("항목은 연쇄 삭제로 함께 사라진다 — 애플리케이션이 지우지 않는다")
        .isEmpty();
  }

  /**
   * 회원 관리(FDH-296)의 core 엔티티 넷이 매핑된 칸 그대로 읽히고, 프로필 조건부 UPDATE 가 실제로 한 행을 바꾼다(SPEC-FDH-294-admin-be
   * 케이스 64).
   *
   * <p>엔티티를 {@code find}로 읽는 것은 매핑된 <strong>모든</strong> 칸이 SELECT 에 실리기 때문이다 — 칸 이름 하나가 어긋나도 여기서
   * 터진다. 코드는 숫자로 읽혀야 한다 — 테스트 스키마가 운영과 같은 {@code BIGINT}라는 뜻이다(케이스 65 와 짝).
   */
  @Test
  @DisplayName("yris_core — 회원 엔티티 넷을 읽고 프로필 닉네임을 조건부로 바꾼다 (FDH-296 케이스 64)")
  void readsMemberEntitiesAndUpdatesProfile() {
    JdbcClient core = JdbcClient.create(coreDataSource);
    UUID uid = UUID.randomUUID();
    long userId =
        core.sql(
                """
                INSERT INTO users (uid, name, created_at, updated_at)
                VALUES (:uid, '회원', now(), now()) RETURNING id
                """)
            .param("uid", uid)
            .query(Long.class)
            .single();
    long profileId =
        core.sql(
                """
                INSERT INTO user_profiles (user_id, birth_date, nickname, nickname_code,
                                           created_at, updated_at)
                VALUES (:userId, DATE '2000-01-01', '아리스', 52781, now(), now()) RETURNING id
                """)
            .param("userId", userId)
            .query(Long.class)
            .single();
    long credentialId =
        core.sql(
                """
                INSERT INTO credential (user_id, provider, provider_user_id)
                VALUES (:userId, 'GOOGLE', 'g-1') RETURNING id
                """)
            .param("userId", userId)
            .query(Long.class)
            .single();
    long emailId =
        core.sql(
                """
                INSERT INTO user_email (user_id, credential_id, email, verified, verified_at)
                VALUES (:userId, :credentialId, 'a@gmail.com', true, now()) RETURNING id
                """)
            .param("userId", userId)
            .param("credentialId", credentialId)
            .query(Long.class)
            .single();

    EntityManager entityManager = coreEntityManagerFactory.createEntityManager();
    try {
      User user = entityManager.find(User.class, userId);
      assertThat(user.getUid()).isEqualTo(uid);
      assertThat(user.getCreatedAt()).isNotNull();
      UserProfile profile = entityManager.find(UserProfile.class, profileId);
      assertThat(profile.getUserId()).isEqualTo(userId);
      assertThat(profile.getNickname()).isEqualTo("아리스");
      assertThat(profile.getNicknameCode()).isEqualTo(52_781L);
      Credential credential = entityManager.find(Credential.class, credentialId);
      assertThat(credential.getProvider()).isEqualTo("GOOGLE");
      UserEmail email = entityManager.find(UserEmail.class, emailId);
      assertThat(email.getCredentialId()).isEqualTo(credentialId);
      assertThat(email.getReplacedAt()).isNull();
    } finally {
      entityManager.close();
    }

    Instant changedAt = Instant.parse("2026-10-20T01:00:00Z");
    Integer updated =
        new TransactionTemplate(coreTransactionManager)
            .execute(
                status ->
                    userProfileRepository.changeNickname(
                        userId, "아리스", 52_781L, "메오", 123L, changedAt));

    assertThat(updated).isEqualTo(1);
    var row =
        core.sql("SELECT nickname, nickname_code, updated_at FROM user_profiles WHERE id = :id")
            .param("id", profileId)
            .query()
            .singleRow();
    assertThat(row.get("nickname")).isEqualTo("메오");
    assertThat(row.get("nickname_code")).isEqualTo(123L);
  }

  /**
   * 닉네임 검토의 core 엔티티가 매핑된 칸 그대로 읽히고(생성 칼럼 {@code max_score} 포함), 목록 프로젝션·잠금 조회·조건부 UPDATE 둘이 실제 표에서
   * 돈다.
   *
   * <p>점수는 {@code NUMERIC} 저장값 그대로({@code 0.4900}) 읽혀야 한다 — {@code double}을 거치면 «반올림하지 않는다»는 계약이
   * 깨진다. 상태 어휘는 JPQL 에 정식 이름 리터럴로 박혀 있어, 열거형을 옮기거나 개명하면 여기서 터진다.
   */
  @Test
  @DisplayName(
      "케이스 58 — yris_core 닉네임 판정 행의 기준값 세 칸을 읽고, 목록 프로젝션·잠금 조회·확인·자동 확인 UPDATE 가 점수·기준값을 바꾸지 않고 돈다")
  void readsAndUpdatesNicknameReview() {
    JdbcClient core = JdbcClient.create(coreDataSource);
    UUID uid = UUID.randomUUID();
    long userId =
        core.sql(
                """
                INSERT INTO users (uid, name, created_at, updated_at)
                VALUES (:uid, '회원', now(), now()) RETURNING id
                """)
            .param("uid", uid)
            .query(Long.class)
            .single();
    long profileId =
        core.sql(
                """
                INSERT INTO user_profiles (user_id, birth_date, nickname, nickname_code,
                                           created_at, updated_at)
                VALUES (:userId, DATE '2000-01-01', '아리스', 123, now(), now()) RETURNING id
                """)
            .param("userId", userId)
            .query(Long.class)
            .single();
    Instant judgedAt = Instant.parse("2026-10-19T08:30:00Z");
    core.sql(
            """
            INSERT INTO nickname_ai_review (user_profile_id, nickname, inappropriate, political,
                                            impersonation, inappropriate_threshold,
                                            political_threshold, impersonation_threshold,
                                            judged_at, status)
            VALUES (:profileId, '아리스', 0.49, 0, 0.02, 0.65, 0.3, 0.8, :judgedAt, 'UNREVIEWED')
            """)
        .param("profileId", profileId)
        .param("judgedAt", Timestamp.from(judgedAt))
        .update();

    EntityManager entityManager = coreEntityManagerFactory.createEntityManager();
    try {
      NicknameAiReview review = entityManager.find(NicknameAiReview.class, profileId);
      assertThat(review.getNickname()).isEqualTo("아리스");
      assertThat(review.getInappropriate()).isEqualTo(new BigDecimal("0.4900"));
      assertThat(review.getMaxScore()).isEqualTo(new BigDecimal("0.4900"));
      assertThat(review.getInappropriateThreshold()).isEqualTo(new BigDecimal("0.650"));
      assertThat(review.getPoliticalThreshold()).isEqualTo(new BigDecimal("0.300"));
      assertThat(review.getImpersonationThreshold()).isEqualTo(new BigDecimal("0.800"));
      assertThat(review.getJudgedAt()).isEqualTo(judgedAt);
      assertThat(review.getStatus()).isEqualTo(NicknameReviewStatus.UNREVIEWED);
      assertThat(review.getReviewedVia()).isNull();
    } finally {
      entityManager.close();
    }

    TransactionTemplate coreTx = new TransactionTemplate(coreTransactionManager);
    NicknameReviewRow listed =
        coreTx.execute(
            status ->
                nicknameAiReviewRepository
                    .findRows(List.of(NicknameReviewStatus.values()), PageRequest.of(0, 20))
                    .getContent()
                    .getFirst());
    assertThat(listed.getUid()).isEqualTo(uid);
    assertThat(listed.getNicknameCode()).isEqualTo(123L);
    assertThat(listed.getMaxScore()).isEqualTo(new BigDecimal("0.4900"));
    assertThat(listed.getInappropriateThreshold()).isEqualTo(new BigDecimal("0.650"));
    assertThat(listed.getPoliticalThreshold()).isEqualTo(new BigDecimal("0.300"));
    assertThat(listed.getImpersonationThreshold()).isEqualTo(new BigDecimal("0.800"));

    Instant confirmedAt = Instant.parse("2026-10-20T01:00:00Z");
    Integer confirmed =
        coreTx.execute(
            status -> {
              assertThat(nicknameAiReviewRepository.findByUserProfileIdForUpdate(profileId))
                  .isPresent();
              return nicknameAiReviewRepository.confirm(profileId, "아리스", confirmedAt, "admin-example");
            });
    assertThat(confirmed).isEqualTo(1);
    NicknameReviewRow afterConfirm =
        coreTx.execute(status -> nicknameAiReviewRepository.findRow(profileId).orElseThrow());
    assertThat(afterConfirm.getStatus()).isEqualTo(NicknameReviewStatus.REVIEWED);
    assertThat(afterConfirm.getReviewedVia()).isEqualTo(NicknameReviewVia.CONFIRM);
    assertThat(afterConfirm.getReviewedAt()).isEqualTo(confirmedAt);
    assertThat(afterConfirm.getReviewedBy()).isEqualTo("admin-example");
    assertThat(afterConfirm.getInappropriate())
        .as("확인 UPDATE 는 점수를 바꾸지 않는다")
        .isEqualTo(new BigDecimal("0.4900"));
    assertThat(afterConfirm.getPolitical()).isEqualTo(new BigDecimal("0.0000"));
    assertThat(afterConfirm.getImpersonation()).isEqualTo(new BigDecimal("0.0200"));
    assertThat(afterConfirm.getInappropriateThreshold())
        .as("확인 UPDATE 는 기준값을 바꾸지 않는다")
        .isEqualTo(new BigDecimal("0.650"));
    assertThat(afterConfirm.getPoliticalThreshold()).isEqualTo(new BigDecimal("0.300"));
    assertThat(afterConfirm.getImpersonationThreshold()).isEqualTo(new BigDecimal("0.800"));
    Integer confirmedAgain =
        coreTx.execute(
            status ->
                nicknameAiReviewRepository.confirm(profileId, "아리스", confirmedAt, "admin-example2"));
    assertThat(confirmedAgain).as("이미 확인됨이면 조건부 UPDATE 는 0행이다").isZero();

    Integer marked =
        coreTx.execute(
            status ->
                nicknameAiReviewRepository.markReviewedByNicknameChange(
                    profileId, confirmedAt.plusSeconds(60), "admin-example2"));
    assertThat(marked).isEqualTo(1);
    var stored =
        core.sql(
                """
                SELECT status, reviewed_via, reviewed_by, nickname, max_score,
                       inappropriate_threshold, political_threshold, impersonation_threshold
                  FROM nickname_ai_review WHERE user_profile_id = :id
                """)
            .param("id", profileId)
            .query()
            .singleRow();
    assertThat(stored.get("status")).isEqualTo("REVIEWED");
    assertThat(stored.get("reviewed_via")).isEqualTo("NICKNAME_CHANGE");
    assertThat(stored.get("reviewed_by")).isEqualTo("admin-example2");
    assertThat(stored.get("nickname")).isEqualTo("아리스");
    assertThat(stored.get("max_score")).isEqualTo(new BigDecimal("0.4900"));
    assertThat(stored.get("inappropriate_threshold")).isEqualTo(new BigDecimal("0.650"));
    assertThat(stored.get("political_threshold")).isEqualTo(new BigDecimal("0.300"));
    assertThat(stored.get("impersonation_threshold")).isEqualTo(new BigDecimal("0.800"));
  }

  @Test
  @DisplayName("yris_core — User.kind 가 MEMBER·SYSTEM 으로 읽힌다 (FDH-341 케이스 66)")
  void readsUserKind() {
    JdbcClient core = JdbcClient.create(coreDataSource);
    long memberId =
        core.sql(
                """
                INSERT INTO users (uid, name, created_at, updated_at)
                VALUES (:uid, '회원', now(), now()) RETURNING id
                """)
            .param("uid", UUID.randomUUID())
            .query(Long.class)
            .single();
    long systemId =
        core.sql(
                """
                INSERT INTO users (uid, name, kind, created_at, updated_at)
                VALUES (:uid, '진격봇', 'SYSTEM', now(), now()) RETURNING id
                """)
            .param("uid", UUID.randomUUID())
            .query(Long.class)
            .single();

    EntityManager entityManager = coreEntityManagerFactory.createEntityManager();
    try {
      assertThat(entityManager.find(User.class, memberId).getKind()).isEqualTo("MEMBER");
      assertThat(entityManager.find(User.class, systemId).getKind()).isEqualTo("SYSTEM");
    } finally {
      entityManager.close();
    }
  }

  private long insertMinimalAnime() {
    Long animeId =
        new TransactionTemplate(coreTransactionManager)
            .execute(
                status -> {
                  Translation title = translationRepository.save(Translation.empty());
                  return animeRepository.save(Anime.minimal(title.getId())).getId();
                });
    assertThat(animeId).isNotNull();
    return animeId;
  }

  /** 회차 축은 이 레포가 JPA로 다루지 않는다 — 노출 구성이 걸 대상만 원문 SQL로 세운다. */
  private long insertEpisode(long animeId) {
    JdbcClient core = JdbcClient.create(coreDataSource);
    Long seasonId =
        core.sql("INSERT INTO season (anime_id, season_number) VALUES (:animeId, 1) RETURNING id")
            .param("animeId", animeId)
            .query(Long.class)
            .single();
    return core.sql(
            """
            INSERT INTO episode (season_id, anime_id, episode_number, absolute_number)
            VALUES (:seasonId, :animeId, 1, 1) RETURNING id
            """)
        .param("seasonId", seasonId)
        .param("animeId", animeId)
        .query(Long.class)
        .single();
  }

  private long publishAnimeLayout(long animeId, BlockType... blockTypes) {
    Long layoutId =
        new TransactionTemplate(coreTransactionManager)
            .execute(
                status -> {
                  AnimeBlockLayout layout =
                      animeBlockLayoutRepository.save(AnimeBlockLayout.of(animeId));
                  for (int order = 0; order < blockTypes.length; order++) {
                    animeBlockLayoutItemRepository.save(
                        AnimeBlockLayoutItem.of(layout.getId(), blockTypes[order], order + 1));
                  }
                  return layout.getId();
                });
    assertThat(layoutId).isNotNull();
    return layoutId;
  }

  /** 저장된 원문을 순서대로 — 열거로 되읽으면 변환기의 어긋남이 드러나지 않는다. */
  private List<String> storedBlockTypes(String table, String parentColumn, long parentId) {
    return JdbcClient.create(coreDataSource)
        .sql(
            """
            SELECT block_type FROM %s WHERE %s = :parentId ORDER BY display_order
            """
                .formatted(table, parentColumn))
        .param("parentId", parentId)
        .query(String.class)
        .list();
  }

  private List<Long> duplicateAnimeIds(String view) {
    return JdbcClient.create(guideGenDataSource)
        .sql(
            """
            SELECT anime_id FROM contract.%s
             GROUP BY anime_id HAVING count(*) > 1
            """
                .formatted(view))
        .query(Long.class)
        .list();
  }
}
