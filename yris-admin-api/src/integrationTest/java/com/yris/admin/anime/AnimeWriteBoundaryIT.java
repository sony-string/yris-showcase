package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.DeleteAnimeCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimeRegistrationResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeRecordWriter;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.anime.service.OnboardingContractGateway;
import com.yris.admin.anime.service.OnboardingContractGateway.ContractUnavailableException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 중간에 끊겼을 때 <strong>무엇이 남는가</strong> — 이 슬라이스가 원자성 대신 산 것.
 *
 * <p>크로스 DB 쓰기에 2PC가 없으므로 «부분 성공»은 버그가 아니라 설계된 상태다({@code cross-database.md} §4-4). 그 상태가 실제로 어떤
 * 모양인지 — 잔해가 고아 방향인지, 재시도로 수습되는지 — 는 실패를 <strong>실제로 일으켜야</strong> 확인된다. 그래서 이 클래스만 협력자를 스파이로 세운다.
 *
 * <p>스파이를 쓰는 자리는 둘뿐이다: 계약 <strong>장애</strong>(연결·타임아웃 — 실물로 재현할 수단이 없다)와 core 쓰기 실패. 계약의 <strong>검증
 * 거부</strong>는 실물로 낼 수 있으므로 {@code AnimeRegistrationIT}가 실제 계약으로 본다.
 */
@PostgresSpringBootTest
class AnimeWriteBoundaryIT {

  @Autowired private AnimeService animeService;

  @MockitoSpyBean private OnboardingContractGateway onboardingContractGateway;

  @MockitoSpyBean private AnimeRecordWriter animeRecordWriter;

  @MockitoSpyBean private AnimeRepository animeRepository;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    guideGen().sql("DELETE FROM onboarding_config").update();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  /**
   * 두 INSERT가 한 경계에 들었는가 — {@code decisions.md} D-44의 이행 확인.
   *
   * <p>번역 행이 남으면 그것은 <strong>아무도 안 가리키는 고아</strong>다. core 스키마는 고아 0을 불변식으로 두고 감사 뷰까지 걸어 뒀으므로, 이
   * 경계가 없으면 어드민이 그 불변식을 깨는 유일한 주체가 된다.
   */
  @Test
  @DisplayName("작품 INSERT가 실패하면 번역 행도 남지 않고 계약도 불리지 않는다")
  void rollsBackTranslationWhenAnimeInsertFails() {
    willThrow(new DataIntegrityViolationException("강제 실패"))
        .given(animeRepository)
        .save(any(Anime.class));

    assertThatThrownBy(() -> animeService.register(command()))
        .isInstanceOf(DataIntegrityViolationException.class);

    assertThat(count(core(), "translation")).as("같은 트랜잭션이면 함께 롤백된다").isZero();
    assertThat(count(core(), "anime")).isZero();
    assertThat(count(guideGen(), "onboarding_config"))
        .as("core가 커밋되지 않았으므로 계약 호출까지 가지 않는다")
        .isZero();
  }

  /**
   * 계약 장애는 <strong>등록을 실패시키지 않는다</strong>.
   *
   * <p>최소 레코드는 이미 커밋돼 있고 등록 계약이 전체 덮어쓰기라 재시도가 그냥 안전하다 — 되돌리기보다 재시도가 싸다(ARCH §6 D-2). 화면이 그 상태를 알아야
   * 하므로 응답에 플래그로 싣는다.
   */
  @Test
  @DisplayName("등록 중 계약 장애 — 200 · registrationPersisted: false · 작품 행은 남는다")
  void keepsRecordWhenContractIsUnavailableDuringRegistration() {
    willThrow(new ContractUnavailableException("connection refused", null))
        .given(onboardingContractGateway)
        .register(anyLong(), any());

    AnimeRegistrationResult result = animeService.register(command());

    assertThat(result.registrationPersisted()).isFalse();
    assertThat(result.animeId()).isNotNull();
    assertThat(count(core(), "anime")).isEqualTo(1);
    assertThat(count(guideGen(), "onboarding_config")).isZero();
  }

  /** 그 상태에서 {@code PUT}이 곧 복구다 — 재시도 경로가 따로 있는 것이 아니라 갱신 표면이 그것이다. */
  @Test
  @DisplayName("장애 뒤 같은 값으로 갱신하면 복구된다 — 재시도가 곧 복구 경로다")
  void retryThroughUpdateRecoversTheRegistration() {
    willThrow(new ContractUnavailableException("connection refused", null))
        .given(onboardingContractGateway)
        .register(anyLong(), any());
    long animeId = animeService.register(command()).animeId();

    willCallRealMethod().given(onboardingContractGateway).register(anyLong(), any());
    assertThat(animeService.updateRegistration(animeId, command()).registrationPersisted())
        .isTrue();

    assertThat(count(guideGen(), "onboarding_config")).isEqualTo(1);
  }

  /** 갱신은 core를 건드리지 않아 부분 성공이 없다 — 그래서 플래그가 아니라 실패 응답이고, 기존 설정은 그대로다. */
  @Test
  @DisplayName("갱신 중 계약 장애 — 502이고 기존 설정은 무변경")
  void reportsOutageOnUpdateWithoutTouchingStoredRegistration() {
    long animeId = animeService.register(command()).animeId();
    String storedBefore = wikiEntrypointOf(animeId);

    willThrow(new ContractUnavailableException("timeout", null))
        .given(onboardingContractGateway)
        .register(anyLong(), any());

    assertThatThrownBy(
            () ->
                animeService.updateRegistration(animeId, withWikiEntrypoint("changed.fandom.com")))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(ErrorCode.REGISTRATION_CONTRACT_UNAVAILABLE));

    assertThat(wikiEntrypointOf(animeId)).isEqualTo(storedBefore);
  }

  /**
   * 철회는 성공하고 core 삭제가 실패한 뒤 — 남는 것은 «철회됐지만 레코드는 있는 작품»이다.
   *
   * <p>이 방향이 <strong>고아 방향</strong>이다. 반대로 했다면 남는 것은 «없는 작품을 가리키는 등록 설정»이고, 그것은 잡 실행 대상으로 뜬다(ARCH
   * §6 D-7). 재삭제가 수습이 되는 것은 철회가 멱등이기 때문이다 — 두 번째 호출이 최초 스탬프를 갈아치우지 않는다.
   */
  @Test
  @DisplayName("삭제 중간 실패 후 재호출하면 완료되고 철회 스탬프는 최초 값을 유지한다")
  void resumesDeletionAfterCoreDeleteFailure() {
    long animeId = animeService.register(command()).animeId();

    willThrow(new DataIntegrityViolationException("강제 실패"))
        .given(animeRecordWriter)
        .delete(animeId);
    assertThatThrownBy(() -> animeService.delete(new DeleteAnimeCommand(animeId, "kyp")))
        .isInstanceOf(DataIntegrityViolationException.class);

    Map<String, Object> afterFirstAttempt = registrationOf(animeId);
    assertThat(afterFirstAttempt).containsEntry("is_withdrawn", true);
    assertThat(count(core(), "anime")).as("core 삭제는 실패했다 — 되돌리지 않는다").isEqualTo(1);

    willCallRealMethod().given(animeRecordWriter).delete(animeId);
    animeService.delete(new DeleteAnimeCommand(animeId, "kyp"));

    assertThat(count(core(), "anime")).isZero();
    assertThat(registrationOf(animeId))
        .as("이미 철회된 행을 다시 물어도 최초 스탬프를 유지한다(멱등)")
        .containsEntry("withdrawn_at", afterFirstAttempt.get("withdrawn_at"));
  }

  // ─────────────────────────── 픽스처 ───────────────────────────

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

  private static AnimeRegistrationCommand withWikiEntrypoint(String wikiEntrypoint) {
    AnimeRegistrationCommand base = command();
    return new AnimeRegistrationCommand(
        wikiEntrypoint,
        base.anilistMediaIds(),
        base.tmdbSeriesId(),
        base.blockSelection(),
        base.musicSource(),
        base.sourceToggles(),
        base.useSubtitle(),
        base.subtitleBasis(),
        base.actorName());
  }

  private String wikiEntrypointOf(long animeId) {
    return (String) registrationOf(animeId).get("wiki_entrypoint");
  }

  private Map<String, Object> registrationOf(long animeId) {
    return guideGen()
        .sql("SELECT * FROM contract.v_onboarding_registration WHERE anime_id = :id")
        .param("id", animeId)
        .query()
        .singleRow();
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
