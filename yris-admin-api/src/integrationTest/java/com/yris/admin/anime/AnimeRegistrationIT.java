package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SubtitleBasis;
import com.yris.admin.anime.dto.interdomain.command.DeleteAnimeCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimeRegistrationResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.anime.service.ExternalIdConflictFinder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 작품 등록·갱신·삭제를 <strong>실제 계약 위에서</strong> 돌린다.
 *
 * <p>이 슬라이스의 판정 대부분은 계약과의 분담이 성립해야 참이다 — 서버가 어휘를 복제하지 않기로 한 대가로, «계약이 그 값을 받아 주는가»는 계약 실물 없이 확인할 수
 * 없다(SPEC §3.2 · 케이스 17·18). 그래서 여기서는 게이트웨이를 목으로 세우지 않는다.
 *
 * <p>계약 함수는 {@code SECURITY DEFINER}라 호출자 권한과 무관하게 돌고, 뷰는 {@code contract} 스키마에 있다. 픽스처를 raw 테이블에
 * 넣는 것(잡 이력)은 <strong>운영에서는 불가능한 경로</strong>이므로 테스트 전용 커넥션으로만 한다.
 */
@PostgresSpringBootTest
class AnimeRegistrationIT {

  @Autowired private AnimeService animeService;

  @Autowired private ExternalIdConflictFinder externalIdConflictFinder;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  /** 커밋된 상태를 확인하는 테스트라 롤백이 닿지 않는다 — 두 논리 DB를 직접 치운다. */
  @AfterEach
  void clearBothDatabases() {
    guideGen().sql("DELETE FROM pipeline_job").update();
    guideGen().sql("DELETE FROM onboarding_config").update();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("등록")
  class Register {

    @Test
    @DisplayName("작품 행·번역 행·등록 설정이 한 번의 호출로 선다")
    void createsRecordAndRegistration() {
      AnimeRegistrationResult result = animeService.register(command());

      assertThat(result.registrationPersisted()).isTrue();
      assertThat(count(core(), "anime")).isEqualTo(1);
      assertThat(count(core(), "translation")).isEqualTo(1);
      assertThat(registrationOf(result.animeId())).isPresent();
    }

    /**
     * SPEC-FDH-135-anime-write §4 케이스 8-1 — 파트 분할 시즌은 AniList 항목이 파트마다 따로다(SD-14). 계약(0166)까지 통과해야
     * 한다.
     */
    @Test
    @DisplayName("한 시즌에 AniList 식별자 여럿을 보내면 선검증·계약 모두 통과하고 원소가 그대로 저장된다")
    void acceptsMultipleMediaIdsPerSeason() {
      AnimeRegistrationResult result =
          animeService.register(
              withAnilist(List.of(new AnilistMediaId(1, 21), new AnilistMediaId(1, 151_234))));

      assertThat(result.registrationPersisted()).isTrue();
      String stored =
          String.valueOf(registrationOf(result.animeId()).orElseThrow().get("anilist_media_ids"));
      assertThat(stored).contains("\"media_id\": 21").contains("\"media_id\": 151234");
    }

    /** 발급된 것이 <strong>최소</strong> 레코드인지 — 어드민이 제목·장르·회차를 쓰지 않는다는 계약(PRD NFR-4)의 확인이다. */
    @Test
    @DisplayName("발급된 작품 행은 식별자와 게시 상태 말고는 비어 있다")
    void issuesMinimalRecord() {
      long animeId = animeService.register(command()).animeId();

      Map<String, Object> anime =
          core()
              .sql(
                  """
                  SELECT a.genre_code, a.total_episodes, a.cover_asset_key, a.publish_status,
                         t.ko_text, t.en_text
                    FROM anime a JOIN translation t ON t.id = a.title_translation_id
                   WHERE a.id = :id
                  """)
              .param("id", animeId)
              .query()
              .singleRow();

      assertThat(anime)
          .containsEntry("genre_code", null)
          .containsEntry("total_episodes", null)
          .containsEntry("cover_asset_key", null)
          .containsEntry("publish_status", "closed")
          .containsEntry("ko_text", null)
          .containsEntry("en_text", null);
    }

    /**
     * 계약이 <strong>검증 사유로</strong> 거부하는 유일한 실물 경로.
     *
     * <p>서버는 블록 어휘를 모른다(복제하지 않기로 했다) — 어휘 밖 값은 선검증을 통과해 계약까지 가고 거기서 거부된다. 그때 최소 레코드는 이미 커밋돼 있으므로
     * <strong>남는다</strong>. 남기지 않으려면 어휘를 서버에 복제해야 하고, 그것이 이 슬라이스가 거절한 거래다.
     */
    @Test
    @DisplayName("어휘 밖 블록은 계약이 거부하고, 깡통 행은 남는다")
    void leavesOrphanRecordWhenContractRejects() {
      assertThatThrownBy(() -> animeService.register(withBlockSelection(List.of("foo-block"))))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(ErrorCode.REGISTRATION_CONTRACT_REJECTED));

      assertThat(count(core(), "anime")).as("되돌리지 않는다 — 회수는 화면과 미완성 등록 조회의 몫이다").isEqualTo(1);
      assertThat(count(guideGen(), "onboarding_config")).isZero();
    }

    /**
     * 서버가 어휘를 몰래 복제·축소하지 않았음을 고정한다.
     *
     * <p>계약이 받아 주는 값을 서버가 거부하면 «저장이 안 되는데 아무 데도 이유가 없는» 상태가 된다. 어휘가 늘 때 먼저 빨개지는 자리를 여기 둔다.
     */
    @Test
    @DisplayName("계약 어휘 전량(블록 10종·토글 2키·원천 4종)을 서버가 하나도 거부하지 않는다")
    void acceptsEveryValueTheContractAllows() {
      List<String> everyBlock =
          List.of(
              "episode-summary",
              "character-graph",
              "season-summary",
              "clue-board",
              "timeline",
              "music-releases",
              "world-memo",
              "battle-record",
              "deduction-board",
              "ability-table");

      for (String musicSource : List.of("wiki_catalog", "manual", "episode_infobox")) {
        AnimeRegistrationResult result =
            animeService.register(
                new AnimeRegistrationCommand(
                    "onepiece.fandom.com",
                    List.of(new AnilistMediaId(1, nextMediaId())),
                    (long) nextMediaId(),
                    everyBlock,
                    musicSource,
                    new SourceToggles(true, true),
                    null,
                    null,
                    "kyp"));

        assertThat(result.registrationPersisted()).isTrue();
      }

      // none은 삽입곡 블록과 함께 쓸 수 없으므로 그 블록만 빼고 확인한다(서버 선검증 규칙).
      List<String> withoutMusic =
          everyBlock.stream().filter(block -> !"music-releases".equals(block)).toList();
      assertThat(
              animeService
                  .register(
                      new AnimeRegistrationCommand(
                          "onepiece.fandom.com",
                          List.of(new AnilistMediaId(1, nextMediaId())),
                          (long) nextMediaId(),
                          withoutMusic,
                          "none",
                          null,
                          null,
                          null,
                          "kyp"))
                  .registrationPersisted())
          .isTrue();
    }
  }

  @Nested
  @DisplayName("외부 식별자 중복")
  class ExternalIdConflict {

    @Test
    @DisplayName("AniList 식별자가 하나라도 겹치면 409 — 집합 교집합으로 판정한다")
    void rejectsOverlappingAnilistSet() {
      long existing =
          animeService.register(withAnilist(List.of(new AnilistMediaId(1, 21)))).animeId();

      assertThatThrownBy(
              () ->
                  animeService.register(
                      withAnilist(
                          List.of(new AnilistMediaId(1, 151_234), new AnilistMediaId(2, 21)))))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXTERNAL_ID_CONFLICT);
                assertThat(exception.getMessage())
                    .contains("21")
                    .contains(String.valueOf(existing));
              });
    }

    @Test
    @DisplayName("TMDB 식별자가 겹쳐도 409")
    void rejectsDuplicateTmdbSeriesId() {
      animeService.register(command());

      assertThatThrownBy(
              () -> animeService.register(withAnilist(List.of(new AnilistMediaId(1, 999_001)))))
          .isInstanceOf(AnimeException.class);
    }

    /** 오등록을 지우고 같은 식별자로 다시 올리는 것이 이 스토리의 주 시나리오다 — 철회분이 모수에 남으면 그 경로가 잠긴다. */
    @Test
    @DisplayName("철회된 등록의 식별자는 다시 쓸 수 있다")
    void ignoresWithdrawnRegistrations() {
      long animeId = animeService.register(command()).animeId();
      animeService.delete(new DeleteAnimeCommand(animeId, "kyp"));

      assertThat(animeService.register(command()).registrationPersisted()).isTrue();
    }

    @Test
    @DisplayName("갱신은 자기 식별자를 자기와 겹친다고 하지 않는다")
    void excludesItselfOnUpdate() {
      long animeId = animeService.register(command()).animeId();

      assertThat(animeService.updateRegistration(animeId, command()).registrationPersisted())
          .isTrue();
    }
  }

  @Nested
  @DisplayName("설정 갱신")
  class UpdateRegistration {

    /** 부분 갱신이 아니다 — 안 보낸 항목이 유지되는지 초기화되는지가 호출자마다 갈리지 않게 계약이 전체 덮어쓰기 하나로 고정돼 있다. */
    @Test
    @DisplayName("보낸 값 전체가 저장되고 안 보낸 항목은 계약 기본값으로 접힌다")
    void overwritesEverything() {
      long animeId = animeService.register(command()).animeId();

      animeService.updateRegistration(
          animeId,
          new AnimeRegistrationCommand(
              "op.fandom.com",
              List.of(new AnilistMediaId(1, 21)),
              37_854L,
              List.of("timeline"),
              "manual",
              null,
              null,
              null,
              "kyp"));

      Map<String, Object> registration = registrationOf(animeId).orElseThrow();
      assertThat(registration).containsEntry("wiki_entrypoint", "op.fandom.com");
      assertThat(registration.get("block_selection").toString()).contains("timeline");
      assertThat(registration).containsEntry("music_source", "manual");
      assertThat(registration.get("source_toggles").toString())
          .as("안 보낸 소스 토글은 유지가 아니라 계약 기본값(빈 객체)으로 접힌다")
          .isEqualTo("{}");
    }

    @Test
    @DisplayName("없는 작품이면 404 — 계약을 부르기 전에 막는다")
    void rejectsMissingAnime() {
      assertThatThrownBy(() -> animeService.updateRegistration(999_999L, command()))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ANIME_NOT_FOUND));
    }
  }

  /**
   * SPEC-FDH-135-plot-basis-api 케이스 1·2·3·7 — 자막 보충과 회차 지정이 등록 계약까지 실제로 닿는가.
   *
   * <p>계약이 객체 하나로 두 칸을 통째로 바꾸고(생략 = 유지), 저장값으로 «자막 보충 × 자막 수집»을 다시 판정한다 — 둘 다 계약 실물 없이는 확인할 수 없다.
   */
  @Nested
  @DisplayName("자막 보충·회차 지정")
  class SubtitleBasisRegistration {

    @Test
    @DisplayName("등록이 자막 보충과 회차 지정을 등록 설정에 싣는다")
    void registersSubtitleModeAndBasis() {
      long animeId =
          animeService
              .register(withSubtitle(true, new SubtitleBasis(List.of(102, 101), 121)))
              .animeId();

      assertThat(subtitleCells(animeId))
          .containsEntry("use_subtitle", true)
          .containsEntry("ordinals", "101,102")
          .containsEntry("subtitle_basis_from", 121);
    }

    @Test
    @DisplayName("갱신이 「N화 이후」를 지우고, 두 필드를 비운 갱신은 저장값을 유지한다")
    void clearsOpenStartAndKeepsCellsWhenOmitted() {
      long animeId =
          animeService
              .register(withSubtitle(true, new SubtitleBasis(List.of(101, 102), 121)))
              .animeId();

      animeService.updateRegistration(
          animeId, withSubtitle(true, new SubtitleBasis(List.of(101), null)));
      assertThat(subtitleCells(animeId))
          .containsEntry("ordinals", "101")
          .containsEntry("subtitle_basis_from", null);

      animeService.updateRegistration(animeId, withSubtitle(null, null));
      assertThat(subtitleCells(animeId))
          .as("생략 = 유지 — 이 칸을 모르는 호출이 사람이 고른 회차를 지우지 않는다")
          .containsEntry("use_subtitle", true)
          .containsEntry("ordinals", "101");
    }

    /** 화면은 늘 두 필드를 보내므로 정상 경로에서는 안 생긴다 — 직접 부른 요청이 계약에서 막히는 길을 고정한다. */
    @Test
    @DisplayName("저장값이 자막 보충 켜짐이면 생략 갱신으로 자막 수집을 끌 때 계약이 거부한다")
    void contractRejectsTurningSubsOffUnderStoredSubtitleMode() {
      long animeId = animeService.register(withSubtitle(true, null)).animeId();

      assertThatThrownBy(
              () ->
                  animeService.updateRegistration(
                      animeId, withSubtitle(null, null, new SourceToggles(false, false))))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception ->
                  assertThat(exception.getErrorCode())
                      .isEqualTo(ErrorCode.REGISTRATION_CONTRACT_REJECTED));
      assertThat(subtitleCells(animeId)).containsEntry("use_subtitle", true);
    }

    private Map<String, Object> subtitleCells(long animeId) {
      return guideGen()
          .sql(
              """
              SELECT use_subtitle, array_to_string(subtitle_basis_ordinals, ',') AS ordinals,
                     subtitle_basis_from
                FROM contract.v_onboarding_registration
               WHERE anime_id = :id
              """)
          .param("id", animeId)
          .query()
          .singleRow();
    }
  }

  @Nested
  @DisplayName("삭제")
  class Delete {

    @Test
    @DisplayName("철회 스탬프가 찍히고 작품 행과 번역 행이 함께 사라진다")
    void withdrawsThenDeletes() {
      long animeId = animeService.register(command()).animeId();

      animeService.delete(new DeleteAnimeCommand(animeId, "kyp"));

      assertThat(count(core(), "anime")).isZero();
      assertThat(count(core(), "translation")).as("번역 행은 고아 회수 트리거가 지운다").isZero();
      assertThat(registrationOf(animeId).orElseThrow())
          .as("철회는 행 삭제가 아니라 표시다 — 누가 언제 물렀는지가 감사로 남는다")
          .containsEntry("is_withdrawn", true)
          .containsEntry("withdrawn_by", "kyp");
    }

    /** 뷰가 잡을 작품별로 묶으므로 <strong>행의 존재가 곧 이력 있음</strong>이다. */
    @Test
    @DisplayName("잡 이력이 있으면 409이고 철회도 삭제도 실행되지 않는다")
    void blocksWhenJobHistoryExists() {
      long animeId = animeService.register(command()).animeId();
      insertJobHistory(animeId);

      assertThatThrownBy(() -> animeService.delete(new DeleteAnimeCommand(animeId, "kyp")))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ANIME_DELETE_BLOCKED));

      assertThat(count(core(), "anime")).isEqualTo(1);
      assertThat(registrationOf(animeId).orElseThrow()).containsEntry("is_withdrawn", false);
    }

    /** 철회 계약은 등록 설정 행이 없으면 <strong>거부</strong>한다 — 그래서 건너뛰는 분기가 필요하다. */
    @Test
    @DisplayName("미완성 등록은 철회를 건너뛰고 core만 지운다")
    void skipsWithdrawalWhenRegistrationIsAbsent() {
      long animeId = insertAnimeWithoutRegistration();

      animeService.delete(new DeleteAnimeCommand(animeId, "kyp"));

      assertThat(count(core(), "anime")).isZero();
    }

    @Test
    @DisplayName("없는 작품이면 404")
    void rejectsMissingAnime() {
      assertThatThrownBy(() -> animeService.delete(new DeleteAnimeCommand(999_999L, "kyp")))
          .isInstanceOfSatisfying(
              AnimeException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ANIME_NOT_FOUND));
    }
  }

  /**
   * 후보 조회가 보여 주는 겹침과 저장이 막는 겹침이 <strong>같은 판정</strong>인가.
   *
   * <p>두 벌이 되면 화면이 «괜찮다»고 그린 후보가 저장에서 막히거나 그 반대가 되고, 어느 쪽이 참인지 사람이 알 수 없다(ARCH §6 D-3). 지금은 컴포넌트가
   * 하나라 구조상 같지만, 어느 한쪽이 «간단하니까» 자체 판정을 들이는 순간 조용히 갈린다 — 그 회귀를 여기서 잡는다.
   */
  @Test
  @DisplayName("겹침 판정이 조회와 저장에서 같은 답을 낸다")
  void conflictJudgementAgreesBetweenLookupAndSave() {
    long existing = animeService.register(command()).animeId();

    ExternalIdConflictFinder.Snapshot snapshot = externalIdConflictFinder.snapshot(null);
    assertThat(snapshot.animeUsingAnilistMediaId(21)).contains(existing);
    assertThat(snapshot.animeUsingTmdbSeriesId(37_854L)).contains(existing);
    assertThat(snapshot.animeUsingAnilistMediaId(151_234)).isEmpty();

    assertThatThrownBy(() -> animeService.register(command()))
        .as("조회가 «겹친다»고 한 식별자는 저장에서도 막힌다")
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.EXTERNAL_ID_CONFLICT));

    AnimeRegistrationCommand base = command();
    AnimeRegistrationCommand fresh =
        new AnimeRegistrationCommand(
            base.wikiEntrypoint(),
            List.of(new AnilistMediaId(1, 151_234)),
            99_999L,
            base.blockSelection(),
            base.musicSource(),
            base.sourceToggles(),
            base.useSubtitle(),
            base.subtitleBasis(),
            base.actorName());
    assertThat(animeService.register(fresh).registrationPersisted())
        .as("조회가 «안 겹친다»고 한 식별자는 저장도 통과한다")
        .isTrue();
  }

  /**
   * 잔해를 세는 조회({@code cross-database.md} §4-4 규칙 5).
   *
   * <p>두 커밋 사이에 끊긴 등록은 <strong>조용히</strong> 쌓인다 — 이 조회가 그것을 발견 가능하게 만드는 유일한 수단이다.
   */
  @Test
  @DisplayName("미완성 등록 조회가 등록 설정 없는 작품만 집어낸다")
  void findsIncompleteRegistrations() {
    long complete = animeService.register(command()).animeId();
    long incomplete = insertAnimeWithoutRegistration();

    assertThat(animeService.findIncompleteRegistrations())
        .containsExactly(incomplete)
        .doesNotContain(complete);
  }

  // ─────────────────────────── 픽스처 ───────────────────────────

  private static int mediaIdSequence = 900_000;

  /** 테스트끼리 식별자가 겹치면 의도치 않은 409가 난다 — 중복 판정을 보는 테스트만 값을 명시한다. */
  private static int nextMediaId() {
    return ++mediaIdSequence;
  }

  private static AnimeRegistrationCommand command() {
    return new AnimeRegistrationCommand(
        "onepiece.fandom.com",
        List.of(new AnilistMediaId(1, 21)),
        37_854L,
        List.of("episode-summary"),
        "wiki_catalog",
        new SourceToggles(true, false),
        null,
        null,
        "kyp");
  }

  private static AnimeRegistrationCommand withAnilist(List<AnilistMediaId> anilistMediaIds) {
    AnimeRegistrationCommand base = command();
    return new AnimeRegistrationCommand(
        base.wikiEntrypoint(),
        anilistMediaIds,
        base.tmdbSeriesId(),
        base.blockSelection(),
        base.musicSource(),
        base.sourceToggles(),
        base.useSubtitle(),
        base.subtitleBasis(),
        base.actorName());
  }

  private static AnimeRegistrationCommand withSubtitle(
      Boolean useSubtitle, SubtitleBasis subtitleBasis) {
    return withSubtitle(useSubtitle, subtitleBasis, command().sourceToggles());
  }

  private static AnimeRegistrationCommand withSubtitle(
      Boolean useSubtitle, SubtitleBasis subtitleBasis, SourceToggles sourceToggles) {
    AnimeRegistrationCommand base = command();
    return new AnimeRegistrationCommand(
        base.wikiEntrypoint(),
        base.anilistMediaIds(),
        base.tmdbSeriesId(),
        base.blockSelection(),
        base.musicSource(),
        sourceToggles,
        useSubtitle,
        subtitleBasis,
        base.actorName());
  }

  private static AnimeRegistrationCommand withBlockSelection(List<String> blockSelection) {
    AnimeRegistrationCommand base = command();
    return new AnimeRegistrationCommand(
        base.wikiEntrypoint(),
        base.anilistMediaIds(),
        base.tmdbSeriesId(),
        blockSelection,
        base.musicSource(),
        base.sourceToggles(),
        base.useSubtitle(),
        base.subtitleBasis(),
        base.actorName());
  }

  /** 등록 설정 없이 작품 행만 — 계약 호출이 실패한 뒤 남는 상태와 같은 모양이다. */
  private long insertAnimeWithoutRegistration() {
    Long translationId =
        core()
            .sql("INSERT INTO translation DEFAULT VALUES RETURNING id")
            .query(Long.class)
            .single();
    return core()
        .sql(
            """
            INSERT INTO anime (title_translation_id, publish_status)
            VALUES (:translationId, 'closed') RETURNING id
            """)
        .param("translationId", translationId)
        .query(Long.class)
        .single();
  }

  /** 운영에서 어드민은 이 테이블에 권한이 없다 — 픽스처 주입은 테스트 커넥션에서만 가능한 경로다. */
  private void insertJobHistory(long animeId) {
    guideGen()
        .sql(
            """
            INSERT INTO pipeline_job (job_id, anime_id, job_type, status, created_at, updated_at)
            VALUES (gen_random_uuid(), :animeId, 'onboarding', 'succeeded', now(), now())
            """)
        .param("animeId", animeId)
        .update();
  }

  private Optional<Map<String, Object>> registrationOf(long animeId) {
    List<Map<String, Object>> rows =
        guideGen()
            .sql("SELECT * FROM contract.v_onboarding_registration WHERE anime_id = :id")
            .param("id", animeId)
            .query()
            .listOfRows();
    return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
  }

  private static long count(JdbcClient client, String table) {
    return client.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
