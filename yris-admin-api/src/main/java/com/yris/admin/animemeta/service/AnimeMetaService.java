package com.yris.admin.animemeta.service;

import com.yris.admin.animemeta.dto.interdomain.command.ConfirmSourceMappingCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectAnimeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectEpisodeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaSummaryResult;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaTitleResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeApplyResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeMetaListResult;
import com.yris.admin.animemeta.dto.interdomain.result.SourceMappingListResult;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.common.title.TitleDivergence;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository.ServingTitleRow;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.entity.SourceMappingView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.PendingSourceMappingRow;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository.EpisodeMetaRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * 화면 한 장을 조립한다 — 파이프라인 계약과 서빙 DB를 <strong>함께</strong> 읽고, 교정·확정·반영의 순서를 지휘한다.
 *
 * <p><strong>조립에 트랜잭션 경계를 걸지 않는다.</strong> 두 논리 DB를 읽으므로 어느 한쪽 매니저에 묶으면 나머지 한쪽이 그 경계 밖에서 도는
 * <strong>거짓 신호</strong>만 남는다 — 각 리포지토리가 자기 매니저로 자기 경계를 연다({@code cross-database.md} §4-1의 귀결).
 *
 * <p><strong>반영 상태를 서버가 판정한다.</strong> 화면이 두 값을 비교해 상태를 만들면 비교 규칙이 두 벌이 되고, 같은 회차에 화면마다 다른 배지가 뜬다.
 *
 * <p><strong>쓰기는 파이프라인 먼저, 서빙 나중이다.</strong> 어느 순서든 부분 실패 창은 남고 갈리는 것은 잔해의 성질이다 — 이 순서라면 잔해가
 * 「파이프라인엔 새 제목(수기 표지 붙음), 서빙엔 옛 제목」이라 다음 조회에서 「값이 갈림」으로 보이고, 같은 값으로 다시 교정하면 수렴한다. 반대로 하면 서빙에만 새 값이
 * 남는데 파이프라인 쪽에 수기 표지가 없어 이후 수집이 파이프라인 값을 따로 바꾼다 — 메타 게시는 서빙의 빈 칸만 채우므로 서빙 값을 되돌리지는 않지만, 두 값이 조용히 갈린
 * 채 남는다.
 */
@Service
public class AnimeMetaService {

  /** 그 통산 회차의 서빙 회차 행이 없다. 반영으로 풀리지 않고 메타 게시를 다시 실행해야 한다. */
  public static final String STATE_EPISODE_ABSENT = "episode-absent";

  /** 수집값이 비었고 그 원인이 아직 붙지 못한 소스 항목이다 — 원인을 닫는 자리가 소스 매핑 영역이다. */
  public static final String STATE_SOURCE_MAPPING_UNRESOLVED = "source-mapping-unresolved";

  /** 수집값과 서빙 값이 서로 다르다. 반영하거나 직접 교정한다. */
  public static final String STATE_DIVERGED = "diverged";

  /** 수집값은 있고 서빙 값이 비어 있다. 반영 대상이다. */
  public static final String STATE_MISSING_IN_SERVING = "missing-in-serving";

  /** 손댈 것이 없다 — 수집값과 서빙 값이 같거나, 애초에 반영할 값이 없다. */
  public static final String STATE_APPLIED = "applied";

  /** 반영 결과 — 서빙에 썼다. */
  public static final String OUTCOME_APPLIED = "applied";

  /** 반영 결과 — 쓸 자리가 없어 건너뛰었다. */
  public static final String OUTCOME_SKIPPED = "skipped";

  /** 반영 결과 — 그 행의 쓰기가 실패했다. 나머지 행은 계속 반영된다. */
  public static final String OUTCOME_FAILED = "failed";

  /** 건너뛴 사유 — 반영 상태 어휘를 그대로 쓴다. 화면이 이미 그 값의 문구를 안다. */
  private static final String REASON_EPISODE_ABSENT = STATE_EPISODE_ABSENT;

  /** 실패 사유 — 서빙 쓰기가 장애로 실패했다. 재시도가 복구다. */
  private static final String REASON_WRITE_FAILED = "serving-write-failed";

  /** 화면이 보내는 칸 이름 — 영어. 계약의 칸 이름으로 옮기는 것은 이 클래스가 한다. */
  private static final String FIELD_EN = "en";

  /** 화면이 보내는 칸 이름 — 한국어. */
  private static final String FIELD_KO = "ko";

  /** 제목 길이 상한. 계약에는 상한이 없으나 서빙 칸에 붙여 넣기 사고가 그대로 실리는 것을 막는다. */
  private static final int TITLE_MAX_LENGTH = 500;

  private final AnimeMetaContractGateway contractGateway;
  private final EpisodeTitleWriter episodeTitleWriter;
  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final TranslationRepository translationRepository;

  public AnimeMetaService(
      AnimeMetaContractGateway contractGateway,
      EpisodeTitleWriter episodeTitleWriter,
      AnimeRepository animeRepository,
      EpisodeRepository episodeRepository,
      TranslationRepository translationRepository) {
    this.contractGateway = contractGateway;
    this.episodeTitleWriter = episodeTitleWriter;
    this.animeRepository = animeRepository;
    this.episodeRepository = episodeRepository;
    this.translationRepository = translationRepository;
  }

  /**
   * 탭 상단 한 장 — 제목 4축·잔량 3종·반영 실행 가능 여부.
   *
   * <p>계약 대표 행이 없어도 200이다. 파이프라인이 그 작품을 한 번도 수집하지 않은 정상 상태이고, 그때도 작품 한국어 제목 교정은 열려 있어야 한다 — 한국어 미확보
   * 잔량을 푸는 채널이라 수집 완료를 기다리게 하면 표면 자체가 무용해진다.
   *
   * @throws AnimeMetaException 서빙 축에 그 작품이 없으면 {@code not-found} — 어드민이 등록하지 않은 작품이다
   */
  public AnimeMetaSummaryResult summary(long animeId) {
    requireRegisteredAnime(animeId);
    Optional<AnimeMetaView> animeRow = contractGateway.findAnimeRow(animeId);
    Assembly assembly = assemble(animeId);

    long episodeTitleKoMissing =
        assembly.items().stream().filter(item -> blank(item.collectedKo().value())).count();
    long animeTitleKoMissing = animeRow.map(AnimeMetaView::isTitleKoMissing).orElse(true) ? 1 : 0;
    long notApplied =
        assembly.items().stream().filter(item -> reapplicable(item.applyState())).count();

    String collectedEnglish = animeRow.map(AnimeMetaView::getTitleEnglish).orElse(null);
    String servingEnglish = servingTitleEn(animeId);
    return new AnimeMetaSummaryResult(
        new AnimeMetaTitleResult(
            animeRow.map(AnimeMetaView::getTitleKo).orElse(null),
            animeRow.map(AnimeMetaView::getTitleKoProvenance).orElse(null)),
        animeRow.map(AnimeMetaView::getTitleNative).orElse(null),
        animeRow.map(AnimeMetaView::getTitleRomaji).orElse(null),
        collectedEnglish,
        servingEnglish,
        TitleDivergence.diverged(collectedEnglish, servingEnglish),
        new AnimeMetaSummaryResult.Pending(
            episodeTitleKoMissing + animeTitleKoMissing,
            notApplied,
            assembly.unresolvedSourceMappings()),
        assembly.hasServingEpisodes());
  }

  /** 운영 DB 작품 영어 제목 — 작품 관리 화면이 쓴 값이다. 이 탭은 영어를 고치지 않고 갈림만 보인다(작품·회차 메타 스토리 결정 SD-3). */
  private String servingTitleEn(long animeId) {
    return animeRepository
        .findById(animeId)
        .map(anime -> anime.getTitleTranslationId())
        .flatMap(translationRepository::findById)
        .map(translation -> translation.getEnText())
        .orElse(null);
  }

  /** 회차 목록 — 두 축과 반영 상태, <strong>전량</strong>. 쪽 나누기는 화면이 한다. */
  public EpisodeMetaListResult episodes(long animeId) {
    List<EpisodeMetaListResult.Episode> items = assemble(animeId).items();
    long pending = items.stream().filter(item -> !STATE_APPLIED.equals(item.applyState())).count();
    return new EpisodeMetaListResult(items, items.size(), (int) pending);
  }

  /**
   * 소스 매핑 목록 — 붙은 것과 검수 필요를 함께, 행마다 소화 대기까지 접어 넣는다.
   *
   * <p>대기 표시를 이 응답에 접어 넣는 것은 화면이 필요로 하는 것이 명령 목록이 아니라 <strong>그 행 하나의 상태</strong>이기 때문이다. 조회를 나누면 두
   * 응답의 시점이 어긋나 「목록엔 대기인데 카드엔 없음」이 생기고, 그 틈이 곧 같은 행을 두 번 확정하는 경로다.
   */
  public SourceMappingListResult sourceMappings(long animeId) {
    List<SourceMappingView> rows = contractGateway.findSourceMappings(animeId);
    Map<RowKey, Integer> pendingOrdinals = pendingOrdinalsByRowKey(animeId);

    List<SourceMappingListResult.SourceMapping> items =
        rows.stream()
            .map(
                row -> {
                  RowKey key = new RowKey(row.getSource(), row.getSourceKey());
                  boolean pending = pendingOrdinals.containsKey(key);
                  return new SourceMappingListResult.SourceMapping(
                      row.getSource(),
                      row.getSourceKey(),
                      row.getMappingState(),
                      row.getEpisodeOrdinal(),
                      row.getMarker(),
                      row.getCorrectionChannel(),
                      row.getSourceTitleEn(),
                      row.getSourceTitleKo(),
                      row.getSourceAirDate(),
                      pending,
                      pendingOrdinals.get(key));
                })
            .toList();
    return new SourceMappingListResult(items, items.size());
  }

  /**
   * 작품 한국어 제목 교정 — 계약 먼저, 서빙 나중.
   *
   * <p>서빙에 그 작품 행이 없어도 실패로 보지 않는다. 계약 쪽은 이미 사람 권위 값으로 확정됐고, 서빙에 실리는 시점이 메타 게시로 미뤄질 뿐이라 어드민이 잃는 것이
   * 없다.
   *
   * @throws AnimeMetaException 값이 비면 {@code invalid-request}, 계약 거부면 {@code contract-rejected}, 서빙
   *     쓰기가 장애로 실패하면 {@code upstream-unavailable}
   */
  public void correctAnimeTitle(CorrectAnimeTitleCommand command) {
    String value = requireTitle(command.value());
    contractGateway.correctTitle(
        command.animeId(), ContractFunctionSql.FIELD_TITLE_KO, value, null, command.actorName());
    try {
      episodeTitleWriter.writeAnimeTitleKo(command.animeId(), value);
    } catch (RuntimeException exception) {
      throw pipelineAppliedButServingFailed(exception);
    }
  }

  /**
   * 회차 제목 한 칸 교정 — 계약 먼저, 서빙 나중.
   *
   * <p>그 통산 회차의 서빙 회차 행이 아직 없으면 계약 쪽 반영만 마치고 성공으로 응답한다(메타 게시 전의 정상 상태다). 계약의 회차 축에 없는 회차는 계약이 거부하므로
   * 여기서 따로 막지 않는다 — 축의 정본이 계약이라 서버가 같은 판정을 두 벌로 들면 두 규칙이 갈린다.
   *
   * @throws AnimeMetaException 값·칸 이름·회차 번호가 형식을 어기면 {@code invalid-request}, 계약 거부면 {@code
   *     contract-rejected}, 서빙 쓰기가 장애로 실패하면 {@code upstream-unavailable}
   */
  public void correctEpisodeTitle(CorrectEpisodeTitleCommand command) {
    String value = requireTitle(command.value());
    int ordinal = requireOrdinal(command.episodeOrdinal());
    boolean korean = isKoreanField(command.field());

    contractGateway.correctTitle(
        command.animeId(),
        korean
            ? ContractFunctionSql.FIELD_EPISODE_TITLE_KO
            : ContractFunctionSql.FIELD_EPISODE_TITLE_EN,
        value,
        ordinal,
        command.actorName());
    try {
      episodeTitleWriter.writeEpisodeTitle(
          command.animeId(), ordinal, korean ? value : null, korean ? null : value);
    } catch (RuntimeException exception) {
      throw pipelineAppliedButServingFailed(exception);
    }
  }

  /**
   * 수집분 서빙 반영 — 작품 단위 일괄, <strong>행마다</strong> 결과를 돌려준다.
   *
   * <p>한 행이 실패해도 나머지는 반영된다. 행마다 트랜잭션이 따로 닫히므로 부분 성공이 정상 결과이고, 그래서 응답이 성공·실패 하나로 접히지 않는다.
   *
   * <p>대상은 「반영할 값이 실제로 있는」 행뿐이다 — 수집값이 없거나 이미 같은 값이 서빙에 실린 행은 목록에도 오르지 않는다. 그 회차의 서빙 행이 없으면 회차를 새로
   * 만들지 않고 사유와 함께 건너뛴다.
   *
   * @throws AnimeMetaException 그 작품의 서빙 회차 행이 하나도 없으면 {@code metadata-not-published}
   */
  public EpisodeApplyResult apply(long animeId) {
    if (!episodeRepository.existsByAnimeId(animeId)) {
      throw AnimeMetaException.metadataNotPublished(
          "anime %d has no serving episode row yet".formatted(animeId));
    }

    List<EpisodeApplyResult.Row> results = new ArrayList<>();
    for (EpisodeMetaListResult.Episode item : assemble(animeId).items()) {
      String ko = valueToApply(item.collectedKo().value(), item.servingKo());
      String en = valueToApply(item.collectedEn().value(), item.servingEn());
      if (ko == null && en == null) {
        continue;
      }
      results.add(applyRow(animeId, item.episodeOrdinal(), ko, en));
    }
    return new EpisodeApplyResult(List.copyOf(results));
  }

  /**
   * 소스 항목의 통산 회차 확정 — 명령 적재다.
   *
   * <p>소화 대기 중인 행에 다시 들어와도 막지 않는다. 중복 적재를 막는 것은 그 행의 대기 표시이고, 화면이 우회된 경우까지 서버가 막지는 않는다 — 막으려면 「대기
   * 중」을 판정하는 규칙이 화면과 서버 두 벌로 서고, 그 둘이 갈리면 정상 확정이 거절된다.
   *
   * @throws AnimeMetaException 그 소스 항목이 계약 표면에 없으면 {@code not-found}, 형식 위반이면 {@code
   *     invalid-request}, 계약 거부면 {@code contract-rejected}
   */
  public void confirmSourceMapping(ConfirmSourceMappingCommand command) {
    String source = requireSource(command.source());
    int ordinal = requireOrdinal(command.episodeOrdinal());
    if (!contractGateway.hasSourceMapping(command.animeId(), source, command.sourceKey())) {
      throw AnimeMetaException.notFound(
          "source mapping %s/%s does not exist for anime %d"
              .formatted(source, command.sourceKey(), command.animeId()));
    }
    contractGateway.enqueueSourceMappingCorrect(
        command.animeId(), source, command.sourceKey(), ordinal, command.actorName());
  }

  /**
   * 두 표면을 맞춰 본 결과 — 회차 목록과 잔량, 반영 게이트가 모두 여기서 나온다.
   *
   * <p>세 조회(계약 회차 행 · 서빙 제목 · 미해소 소스 매핑 수)가 한 자리에 모이는 것은 <strong>반영 상태를 판정하는 데 셋이 다 필요하기</strong>
   * 때문이다. 조립을 나누면 같은 판정이 여러 벌로 서고, 그때부터 요약의 잔량과 목록의 배지가 어긋날 수 있다.
   */
  private Assembly assemble(long animeId) {
    List<EpisodeMetaRow> collected = contractGateway.findEpisodeRows(animeId);
    Map<Integer, ServingTitleRow> serving = new HashMap<>();
    for (ServingTitleRow row : episodeRepository.findServingTitles(animeId)) {
      serving.put(row.getAbsoluteNumber(), row);
    }
    long unresolved = contractGateway.countUnresolvedSourceMappings(animeId);
    boolean hasServingEpisodes = !serving.isEmpty();

    List<EpisodeMetaListResult.Episode> items =
        collected.stream()
            .map(
                row ->
                    toEpisode(
                        row,
                        serving.get(row.getEpisodeOrdinal()),
                        unresolved > 0,
                        hasServingEpisodes))
            .toList();
    return new Assembly(items, unresolved, hasServingEpisodes);
  }

  private static EpisodeMetaListResult.Episode toEpisode(
      EpisodeMetaRow collected,
      ServingTitleRow serving,
      boolean hasUnresolvedSourceMapping,
      boolean hasServingEpisodes) {
    return new EpisodeMetaListResult.Episode(
        collected.getEpisodeOrdinal(),
        new AnimeMetaTitleResult(
            collected.getEpisodeTitleEn(), collected.getEpisodeTitleEnProvenance()),
        new AnimeMetaTitleResult(
            collected.getEpisodeTitleKo(), collected.getEpisodeTitleKoProvenance()),
        serving == null ? null : serving.getEnText(),
        serving == null ? null : serving.getKoText(),
        judge(collected, serving, hasUnresolvedSourceMapping, hasServingEpisodes));
  }

  /**
   * 반영 상태 판정 — <strong>위에서부터 먼저 걸리는 것</strong>을 쓴다.
   *
   * <p>「회차가 없어 반영 불가」는 그 작품에 서빙 회차 행이 <strong>하나라도 있을 때만</strong> 성립한다. 메타 게시 전에는 모든 행이 그 상태가 되어
   * 어드민이 할 수 있는 일이 없어 보이는데, 그것은 반영 게이트가 이미 닫아 둔 상황이라 상태로 다시 말할 필요가 없다.
   *
   * <p>「소스 매핑 미확정」의 판정 범위가 회차가 아니라 작품인 것은 계약의 모양 때문이다 — 아직 못 붙은 소스 항목은 정의상 통산 회차를 갖지 않아(그 사실이 곧
   * 미해소다) 어느 회차에 걸린 항목인지를 알 통로가 없다. 그래서 「수집값이 둘 다 비었고 그 작품에 미해소 항목이 있다」가 이 상태가 말할 수 있는 전부다.
   */
  private static String judge(
      EpisodeMetaRow collected,
      ServingTitleRow serving,
      boolean hasUnresolvedSourceMapping,
      boolean hasServingEpisodes) {
    if (hasServingEpisodes && serving == null) {
      return STATE_EPISODE_ABSENT;
    }
    String collectedEn = trimToNull(collected.getEpisodeTitleEn());
    String collectedKo = trimToNull(collected.getEpisodeTitleKo());
    if (collectedEn == null && collectedKo == null) {
      return hasUnresolvedSourceMapping ? STATE_SOURCE_MAPPING_UNRESOLVED : STATE_APPLIED;
    }
    String servingEn = serving == null ? null : trimToNull(serving.getEnText());
    String servingKo = serving == null ? null : trimToNull(serving.getKoText());
    if (diverged(collectedEn, servingEn) || diverged(collectedKo, servingKo)) {
      return STATE_DIVERGED;
    }
    if (missingInServing(collectedEn, servingEn) || missingInServing(collectedKo, servingKo)) {
      return STATE_MISSING_IN_SERVING;
    }
    return STATE_APPLIED;
  }

  private static boolean diverged(String collected, String serving) {
    return collected != null && serving != null && !collected.equals(serving);
  }

  private static boolean missingInServing(String collected, String serving) {
    return collected != null && serving == null;
  }

  /** 반영으로 풀리는 상태인가 — 회차 행이 없는 상태는 반영이 아니라 메타 게시가 푼다. */
  private static boolean reapplicable(String applyState) {
    return STATE_DIVERGED.equals(applyState) || STATE_MISSING_IN_SERVING.equals(applyState);
  }

  /** 그 언어에 실제로 반영할 값 — 수집값이 없거나 서빙에 같은 값이 이미 있으면 {@code null}이다. */
  private static String valueToApply(String collected, String serving) {
    String value = trimToNull(collected);
    if (value == null || value.equals(trimToNull(serving))) {
      return null;
    }
    return collected;
  }

  /** 한 행의 반영. 실패를 삼켜 결과 줄로 바꾸는 것이 「나머지 행은 계속 반영된다」의 구현이다. */
  private EpisodeApplyResult.Row applyRow(long animeId, int episodeOrdinal, String ko, String en) {
    try {
      boolean written = episodeTitleWriter.writeEpisodeTitle(animeId, episodeOrdinal, ko, en);
      return written
          ? new EpisodeApplyResult.Row(episodeOrdinal, OUTCOME_APPLIED, null)
          : new EpisodeApplyResult.Row(episodeOrdinal, OUTCOME_SKIPPED, REASON_EPISODE_ABSENT);
    } catch (RuntimeException exception) {
      return new EpisodeApplyResult.Row(episodeOrdinal, OUTCOME_FAILED, REASON_WRITE_FAILED);
    }
  }

  /** 소화 대기 중인 확정 명령을 행 키로 접는다 — 목록 행과 짝지을 축이 (소스, 소스측 키)다. */
  private Map<RowKey, Integer> pendingOrdinalsByRowKey(long animeId) {
    Map<RowKey, Integer> pending = new HashMap<>();
    for (PendingSourceMappingRow row : contractGateway.findPendingSourceMappingCommands(animeId)) {
      pending.put(new RowKey(row.getSource(), row.getSourceKey()), row.getPendingOrdinal());
    }
    return pending;
  }

  /**
   * 목록 행과 대기 명령을 짝짓는 키.
   *
   * <p>두 값을 문자열로 이어 붙이지 않는다 — 소스 이름이나 소스측 키에 구분자가 들면 서로 다른 두 행이 같은 키가 되고, 그 충돌은 «대기가 아닌 행에 대기 표시가
   * 뜬다»로만 드러난다.
   *
   * @param source 소스 어댑터 이름
   * @param sourceKey 소스측 항목 식별자
   */
  private record RowKey(String source, String sourceKey) {}

  /**
   * 서빙 축에 그 작품이 있는가 — 요약 조회의 부재 판정이다.
   *
   * <p>계약 대표 행이 아니라 서빙 작품 행을 보는 것은 이 화면이 답해야 하는 질문이 「어드민이 등록한 작품인가」이기 때문이다. 계약 대표 행은 수집 산출물이라 등록만
   * 되고 잡을 안 돌린 작품에는 아직 없고, 그 상태는 정상이다.
   */
  private void requireRegisteredAnime(long animeId) {
    if (!animeRepository.existsById(animeId)) {
      throw AnimeMetaException.notFound("anime %d does not exist".formatted(animeId));
    }
  }

  /** 계약을 부르기 전에 거른다 — 계약도 빈 값을 거부하지만 그때는 화면이 사유를 계약 거부로 읽는다. */
  private static String requireTitle(String value) {
    String trimmed = trimToNull(value);
    if (trimmed == null) {
      throw AnimeMetaException.invalidRequest("value must not be blank");
    }
    if (trimmed.length() > TITLE_MAX_LENGTH) {
      throw AnimeMetaException.invalidRequest(
          "value must be at most %d characters".formatted(TITLE_MAX_LENGTH));
    }
    return trimmed;
  }

  private static int requireOrdinal(Integer episodeOrdinal) {
    if (episodeOrdinal == null || episodeOrdinal < 1) {
      throw AnimeMetaException.invalidRequest("episodeOrdinal must be a positive integer");
    }
    return episodeOrdinal;
  }

  private static String requireSource(String source) {
    String trimmed = trimToNull(source);
    if (trimmed == null) {
      throw AnimeMetaException.invalidRequest("source must not be blank");
    }
    return trimmed;
  }

  /** 화면의 칸 이름을 계약의 칸 이름으로 옮기기 전에 어휘부터 가른다. */
  private static boolean isKoreanField(String field) {
    if (FIELD_KO.equals(field)) {
      return true;
    }
    if (FIELD_EN.equals(field)) {
      return false;
    }
    throw AnimeMetaException.invalidRequest(
        "field must be one of %s, %s".formatted(FIELD_EN, FIELD_KO));
  }

  /**
   * 이중 쓰기의 뒤 단계가 실패했다 — 앞 단계는 이미 반영된 뒤다.
   *
   * <p>앞 단계를 되돌리지 않는다. 되돌리면 수기 표지까지 함께 사라져 다음 재수집이 옛 값을 다시 실어 오고, 어드민이 고친 사실 자체가 없어진다. 대신 그 사실을 응답에
   * 실어 어드민이 같은 값으로 다시 저장하게 한다 — 그것이 이 상태의 복구 경로다.
   */
  private static AnimeMetaException pipelineAppliedButServingFailed(RuntimeException cause) {
    return AnimeMetaException.upstreamUnavailable(
        "pipeline already applied but serving write failed: %s".formatted(cause.getMessage()));
  }

  private static boolean blank(String value) {
    return trimToNull(value) == null;
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  /**
   * 조립 결과 — 회차 행과, 그것을 판정하는 데 쓴 두 사실.
   *
   * @param items 회차 전량. 통산 회차 오름차순
   * @param unresolvedSourceMappings 아직 회차에 붙지 못한 소스 항목 수
   * @param hasServingEpisodes 그 작품에 서빙 회차 행이 하나라도 있는가 — 반영 게이트의 판정값이다
   */
  private record Assembly(
      List<EpisodeMetaListResult.Episode> items,
      long unresolvedSourceMappings,
      boolean hasServingEpisodes) {}
}
