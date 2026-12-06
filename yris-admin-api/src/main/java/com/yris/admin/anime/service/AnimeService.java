package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.DeleteAnimeCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimeRegistrationResult;
import com.yris.admin.anime.dto.interdomain.result.PlotBasisResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.ExternalIdConflictFinder.Snapshot;
import com.yris.admin.anime.service.OnboardingContractGateway.ContractRejectedException;
import com.yris.admin.anime.service.OnboardingContractGateway.ContractUnavailableException;
import com.yris.admin.anime.service.OnboardingContractGateway.PlotBasisSnapshot;
import com.yris.admin.crossdb.guidegen.entity.EpisodePlotBasisView;
import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 작품 등록·설정 갱신·삭제 — <strong>두 논리 DB에 걸친 쓰기를 순서로 감당하는</strong> 자리.
 *
 * <p>크로스 DB 원자성은 없다(2PC 아님 · DB별 커밋). 대신 {@code cross-database.md} §4-4의 순서 규약을 지킨다:
 *
 * <ul>
 *   <li><strong>한 트랜잭션에 두 DB 쓰기를 넣지 않는다</strong> — core 경계를 커밋한 <em>뒤</em> 그 밖에서 계약을 부른다. 한 경계에 넣으면
 *       원자적이라는 거짓 신호만 코드에 남는다.
 *   <li><strong>가리켜질 쪽을 먼저 커밋한다</strong> — 등록 설정이 {@code anime_id}로 작품을 가리키므로 core가 먼저다. 잔해는 «아무도 안
 *       가리키는 작품 행» = 미완성 등록이고, 뒤집으면 «없는 작품을 가리키는 등록 설정»이 잡 실행 대상으로 뜬다.
 *   <li><strong>삭제는 반대 방향이다</strong> — 지울 때는 가리키는 쪽(등록 설정)을 먼저 내려야 잔해가 고아가 된다(ARCH §6 D-7).
 * </ul>
 *
 * <p><strong>이 클래스에는 트랜잭션 경계가 없다.</strong> 메서드마다 두 DB를 오가므로 어느 한 매니저에 묶으면 그 경계가 실제 커밋 단위와 어긋난다.
 * core 쓰기 경계는 {@link AnimeRecordWriter}가 별도 빈으로 진다(자기 호출은 프록시를 타지 않는다).
 */
@Service
public class AnimeService {

  private static final Logger LOG = LoggerFactory.getLogger(AnimeService.class);

  /** 수집이 끝난 회차의 수집 상태 — 판정이 없으면 위키 원천이다. */
  private static final String COLLECTION_SUCCESS = "success";

  private static final String PLOT_BASIS_WIKI = "wiki";

  /** 아직 수집하지 않아(또는 수집이 끝나지 않아) 원천이 정해지지 않은 회차. */
  private static final String PLOT_BASIS_PENDING = "pending";

  private final AnimeRecordWriter animeRecordWriter;
  private final OnboardingContractGateway onboardingContractGateway;
  private final ExternalIdConflictFinder externalIdConflictFinder;

  public AnimeService(
      AnimeRecordWriter animeRecordWriter,
      OnboardingContractGateway onboardingContractGateway,
      ExternalIdConflictFinder externalIdConflictFinder) {
    this.animeRecordWriter = animeRecordWriter;
    this.onboardingContractGateway = onboardingContractGateway;
    this.externalIdConflictFinder = externalIdConflictFinder;
  }

  /**
   * 작품 등록 — 최소 레코드를 발급·커밋한 뒤 등록 계약을 부른다.
   *
   * <p>계약 호출이 <strong>장애로</strong> 실패해도 최소 레코드를 되돌리지 않는다. 등록 계약이 전체 덮어쓰기라 재시도가 그냥 안전하고, 되돌리기보다 재시도가
   * 싸다(ARCH §6 D-2). 남는 상태는 응답의 {@code registrationPersisted: false}로 드러나며 재시도 경로가 곧 {@code PUT
   * …/registration}이다.
   *
   * <p>계약이 <strong>검증 사유로</strong> 거부하면 같은 잔해가 남지만 응답은 {@code 500}이다 — 재시도해도 영영 실패하므로 «다시 해 보라»는
   * 신호를 주면 안 된다.
   */
  public AnimeRegistrationResult register(AnimeRegistrationCommand command) {
    AnimeRegistrationValidator.validate(command);
    rejectExternalIdConflict(command, null);

    long animeId = animeRecordWriter.insertMinimalAnime();

    try {
      onboardingContractGateway.register(animeId, command);
    } catch (ContractUnavailableException exception) {
      LOG.warn("등록 계약 호출이 장애로 실패했다 — 미완성 등록으로 남는다. animeId={}", animeId, exception);
      return new AnimeRegistrationResult(animeId, false);
    } catch (ContractRejectedException exception) {
      throw driftAlert(animeId, exception);
    }
    return new AnimeRegistrationResult(animeId, true);
  }

  /**
   * 등록 설정 갱신 — 계약 함수를 그대로 다시 부른다(전체 덮어쓰기).
   *
   * <p>core를 건드리지 않으므로 부분 성공이 없다. 장애면 {@code 502}이고 기존 설정은 그대로 남는다.
   */
  public AnimeRegistrationResult updateRegistration(
      long animeId, AnimeRegistrationCommand command) {
    requireAnimeExists(animeId);
    AnimeRegistrationValidator.validate(command);
    rejectExternalIdConflict(command, animeId);

    try {
      onboardingContractGateway.register(animeId, command);
    } catch (ContractUnavailableException exception) {
      throw AnimeException.registrationContractUnavailable(exception.getMessage());
    } catch (ContractRejectedException exception) {
      throw driftAlert(animeId, exception);
    }
    return new AnimeRegistrationResult(animeId, true);
  }

  /**
   * 작품 삭제 — ① 잡 이력 확인 → ② 등록 설정 철회 → ③ core 레코드 삭제.
   *
   * <p>세 단계는 <strong>각각 독립</strong>이다. ②와 ③ 사이에 트랜잭션이 없고, 중간에 끊기면 남는 것은 «철회됐지만 레코드는 있는 작품»이라 다시 부르면
   * 수습된다 — 철회는 멱등이고 core {@code DELETE}는 자연 멱등이다.
   *
   * <p>등록 설정 행이 없으면 ②를 건너뛴다. 철회 계약은 <strong>없는 등록을 물면 거부</strong>하기 때문이다(오타로 친 식별자에 «철회했다»를 돌려주지
   * 않으려는 계약 쪽 의도다).
   */
  public void delete(DeleteAnimeCommand command) {
    long animeId = command.animeId();
    requireAnimeExists(animeId);

    if (onboardingContractGateway.hasJobHistory(animeId)) {
      throw AnimeException.animeDeleteBlocked(
          "anime %d has guide generation job history".formatted(animeId));
    }
    if (onboardingContractGateway.hasRegistration(animeId)) {
      onboardingContractGateway.withdraw(animeId, command.actorName());
    }
    animeRecordWriter.delete(animeId);
  }

  /**
   * 회차별 줄거리 원천 — 회차 목록·개요 카드·잡 실행 카드가 함께 읽는다(ARCH-FDH-135 §6 D-13).
   *
   * <p>회차마다 원천을 이렇게 가른다: 판정이 있으면 그 원천 · 판정이 없고 수집이 끝났으면 위키(판정 없는 회차는 위키 원천이다) · 그 밖은 아직 정해지지 않았다.
   * 판정 규칙 자체는 다시 계산하지 않는다 — 정본은 파이프라인 판정 장부다.
   *
   * @throws AnimeException 작품이 없을 때({@code anime-not-found})
   */
  public PlotBasisResult plotBasis(long animeId) {
    requireAnimeExists(animeId);
    PlotBasisSnapshot snapshot = onboardingContractGateway.readPlotBasis(animeId);
    OnboardingRegistrationView registration = snapshot.registration();
    if (registration == null) {
      return PlotBasisResult.none();
    }
    return new PlotBasisResult(
        registration.isUseSubtitle(),
        new PlotBasisResult.SubtitleBasis(
            registration.getSubtitleBasisOrdinals(), registration.getSubtitleBasisFrom()),
        snapshot.episodes().stream()
            .map(
                episode ->
                    new PlotBasisResult.Episode(
                        episode.getEpisodeOrdinal(),
                        plotBasisState(episode),
                        episode.getReason(),
                        episode.getWikiEnglishChars()))
            .toList());
  }

  /**
   * 미완성 등록 — 작품 행은 있는데 등록 설정이 없는 작품.
   *
   * <p>§4-4 규칙 5가 요구하는 «잔해를 세는 조회»다. 화면은 이 스토리가 만들지 않으므로(작품 목록은 FDH-132) 운영 조회로 둔다.
   */
  public List<Long> findIncompleteRegistrations() {
    return onboardingContractGateway.findIncompleteRegistrationAnimeIds();
  }

  /**
   * 계약이 검증 사유로 거부했다 — <strong>로그 자체가 드리프트 경보</strong>다.
   *
   * <p>폼이 닫힌 어휘로만 값을 만드는데도 계약이 거부했다면 서버 선검증과 계약 검증이 갈렸다는 뜻이라, 정상 경로에서는 이 자리에 도달하지 않아야 한다(ARCH §7).
   */
  private AnimeException driftAlert(long animeId, ContractRejectedException exception) {
    LOG.error("등록 계약이 검증 사유로 거부했다 — 서버 선검증과 계약 검증이 갈렸다(드리프트). animeId={}", animeId, exception);
    return AnimeException.registrationContractRejected(animeId, exception.getMessage());
  }

  private static String plotBasisState(EpisodePlotBasisView episode) {
    if (episode.getBasis() != null) {
      return episode.getBasis();
    }
    return COLLECTION_SUCCESS.equals(episode.getCollectionStatus())
        ? PLOT_BASIS_WIKI
        : PLOT_BASIS_PENDING;
  }

  private void requireAnimeExists(long animeId) {
    if (!animeRecordWriter.exists(animeId)) {
      throw AnimeException.animeNotFound(animeId);
    }
  }

  /**
   * 외부 작품 식별자 중복 판정 — 규칙은 {@link ExternalIdConflictFinder}가 소유한다.
   *
   * <p>여기서 하는 일은 «겹치면 던진다»뿐이다. 판정 자체를 이 클래스가 들고 있으면 후보 조회 쪽 판정과 두 벌이 되고, 화면이 «괜찮다»고 그린 후보가 저장에서 막히는
   * 어긋남이 생긴다(ARCH §6 D-3).
   *
   * @param selfAnimeId 갱신이면 대상 작품 식별자 — 자기 행을 모수에서 뺀다. 등록이면 {@code null}
   */
  private void rejectExternalIdConflict(AnimeRegistrationCommand command, Long selfAnimeId) {
    Snapshot snapshot = externalIdConflictFinder.snapshot(selfAnimeId);

    for (AnilistMediaId entry : command.anilistMediaIds()) {
      snapshot
          .animeUsingAnilistMediaId(entry.mediaId())
          .ifPresent(
              owner -> {
                throw AnimeException.externalIdConflict(
                    "anilist mediaId %d is already used by anime %d"
                        .formatted(entry.mediaId(), owner));
              });
    }
    snapshot
        .animeUsingTmdbSeriesId(command.tmdbSeriesId())
        .ifPresent(
            owner -> {
              throw AnimeException.externalIdConflict(
                  "tmdbSeriesId %d is already used by anime %d"
                      .formatted(command.tmdbSeriesId(), owner));
            });
  }
}
