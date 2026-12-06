package com.yris.admin.overview.service;

import com.yris.admin.common.observability.TraceUrlAssembler;
import com.yris.admin.crossdb.guidegen.entity.JobStatusView;
import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import com.yris.admin.crossdb.guidegen.repository.AnimeOverviewViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeOverviewViewRepository.AnimeProgressRow;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleAbsenceQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleMappingViewRepository;
import com.yris.admin.overview.dto.interdomain.result.AnimeProgressResult;
import com.yris.admin.overview.dto.interdomain.result.BlockingSignalsResult;
import com.yris.admin.overview.dto.interdomain.result.JobHistoryResult;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult.AnilistMediaId;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult.SourceToggles;
import com.yris.admin.overview.exception.AnimeOverviewException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 개요 탭의 영역 넷이 계약 뷰를 읽는 자리 — 히어로·등록 설정·차단 배너·실행 이력.
 *
 * <p>네 조회가 서로를 부르지 않는다. 화면이 영역별로 실패를 격리하므로, 한 영역의 조회가 다른 영역의 값을 필요로 하는 순간 그 격리가 무너진다.
 *
 * <p><strong>계약 원문을 열지 않는 값이 둘 있다</strong>: 단계 상태 사전과 대상 키가 그렇다. 서버가 키를 손대면 계약이 단계나 유형을 하나 늘릴 때마다
 * 어드민도 함께 고쳐야 하고, 그 사이에 화면은 계약이 이미 주고 있는 값을 못 받는다. 반대로 <strong>등록 설정의 두 목록은 옮긴다</strong> — 그쪽은 이
 * 응답이 편집 폼의 프리필 재료라, 저장 직전에 화면이 다시 번역해야 하는 형태로 내리면 옮김이 두 벌이 된다.
 *
 * <p>트랜잭션 매니저 이름을 매번 적는다 — 근거는 {@code yris-docs/context/backend/cross-database.md}의 매니저 명시 규칙 참조.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class AnimeOverviewReader {

  private final AnimeOverviewViewRepository animeOverviewViewRepository;
  private final OnboardingRegistrationViewRepository registrationViewRepository;
  private final SubtitleMappingViewRepository subtitleMappingViewRepository;
  private final SubtitleAbsenceQueueViewRepository subtitleAbsenceQueueViewRepository;
  private final JobStatusViewRepository jobStatusViewRepository;
  private final StageStatesTranslator stageStatesTranslator;
  private final TraceUrlAssembler traceUrlAssembler;
  private final ObjectMapper objectMapper;

  public AnimeOverviewReader(
      AnimeOverviewViewRepository animeOverviewViewRepository,
      OnboardingRegistrationViewRepository registrationViewRepository,
      SubtitleMappingViewRepository subtitleMappingViewRepository,
      SubtitleAbsenceQueueViewRepository subtitleAbsenceQueueViewRepository,
      JobStatusViewRepository jobStatusViewRepository,
      StageStatesTranslator stageStatesTranslator,
      TraceUrlAssembler traceUrlAssembler,
      ObjectMapper objectMapper) {
    this.animeOverviewViewRepository = animeOverviewViewRepository;
    this.registrationViewRepository = registrationViewRepository;
    this.subtitleMappingViewRepository = subtitleMappingViewRepository;
    this.subtitleAbsenceQueueViewRepository = subtitleAbsenceQueueViewRepository;
    this.jobStatusViewRepository = jobStatusViewRepository;
    this.stageStatesTranslator = stageStatesTranslator;
    this.traceUrlAssembler = traceUrlAssembler;
    this.objectMapper = objectMapper;
  }

  /**
   * 히어로 한 줄.
   *
   * <p>잡 이력이 없으면 표시명만 서고 나머지는 비거나 0이다 — 그 상태가 오류가 아니라 «아직 아무것도 안 돌렸다»는 답이다.
   *
   * @param animeId 대상 작품
   * @throws AnimeOverviewException 등록 이력이 없는 작품일 때
   */
  public AnimeProgressResult progress(long animeId) {
    AnimeProgressRow row =
        animeOverviewViewRepository.findProgress(animeId).orElseThrow(() -> notRegistered(animeId));
    return new AnimeProgressResult(
        row.getDisplayTitle(), row.getJobCount(), row.getProgressedThrough(), latestJob(row));
  }

  /**
   * 등록 설정 카드 — 등록 표면을 그대로 내린다.
   *
   * @param animeId 대상 작품
   * @throws AnimeOverviewException 등록 이력이 없는 작품일 때
   */
  public RegistrationSettingsResult registration(long animeId) {
    OnboardingRegistrationView registration =
        registrationViewRepository.findById(animeId).orElseThrow(() -> notRegistered(animeId));
    return new RegistrationSettingsResult(
        registration.getWikiEntrypoint(),
        sourceToggles(registration.getSourceToggles()),
        anilistMediaIds(registration.getAnilistMediaIds()),
        registration.getTmdbSeriesId(),
        registration.getBlockSelection(),
        registration.getMusicSource(),
        registration.getWithdrawnAt(),
        registration.getWithdrawnBy(),
        registration.isUseSubtitle(),
        new RegistrationSettingsResult.SubtitleBasis(
            registration.getSubtitleBasisOrdinals(), registration.getSubtitleBasisFrom()));
  }

  /**
   * 차단 신호 2종의 건수.
   *
   * <p>존재하지 않는 작품도 «0건»으로 답한다 — 세는 조회에는 부재라는 상태가 없고, 배너를 숨기는 것이 그 작품에 대한 정확한 표현이다.
   *
   * @param animeId 대상 작품
   */
  public BlockingSignalsResult blockingSignals(long animeId) {
    return new BlockingSignalsResult(
        subtitleMappingViewRepository.countByAnimeIdAndMappingState(
            animeId, ContractViewSql.SUBTITLE_MAPPING_UNRESOLVED),
        subtitleAbsenceQueueViewRepository.countByAnimeId(animeId));
  }

  /**
   * 실행 이력 — 그 작품의 잡 전량이 발주 시각 역순으로 온다.
   *
   * <p>존재하지 않는 작품도 빈 목록이다. 목록 조회에서 «없는 작품»과 «한 번도 안 돌린 작품»은 화면이 같은 자리(빈 카드)로 그린다.
   *
   * @param animeId 대상 작품
   */
  public JobHistoryResult jobs(long animeId) {
    List<JobHistoryResult.Item> items = new ArrayList<>();
    for (JobStatusView job :
        jobStatusViewRepository.findByAnimeIdOrderByQueuedAtDescJobIdDesc(animeId)) {
      items.add(
          new JobHistoryResult.Item(
              job.getJobId(),
              job.getJobType(),
              job.getStatus(),
              stageStatesTranslator.toApiKeys(readJson(job.getStageStates())),
              job.getFailureReason(),
              range(job.getRequestedStart(), job.getRequestedEnd()),
              job.isRequestedIsEmpty(),
              range(job.getEffectiveStart(), job.getEffectiveEnd()),
              job.getEffectiveIsEmpty(),
              traceUrlAssembler.assemble(job.getTraceId()),
              job.getQueuedAt(),
              job.getCancelRequestedAt(),
              job.getCancelRequestedBy()));
    }
    return new JobHistoryResult(items);
  }

  private static AnimeOverviewException notRegistered(long animeId) {
    return AnimeOverviewException.notFound("anime %d is not registered".formatted(animeId));
  }

  /** 최근 실행 — 잡 종류가 비어 있으면 실행 이력이 아예 없다는 뜻이라 최근 실행 자체가 없다. */
  private AnimeProgressResult.LatestJob latestJob(AnimeProgressRow row) {
    if (row.getLatestJobType() == null) {
      return null;
    }
    return new AnimeProgressResult.LatestJob(
        row.getLatestJobType(),
        row.getLatestStatus(),
        traceUrlAssembler.assemble(row.getLatestTraceId()));
  }

  /**
   * 회차 구간 — 한쪽만 있는 상태를 만들지 않는다.
   *
   * <p>계약이 두 값을 같은 시점에 함께 쓰므로 함께 서거나 함께 빈다. 그럼에도 둘 다 있는지 보는 것은, 한쪽만 실린 행이 오면 «시작 없는 구간»이 화면에 그려지기
   * 때문이다.
   */
  private static JobHistoryResult.EpisodeRange range(Integer start, Integer end) {
    if (start == null || end == null) {
      return null;
    }
    return new JobHistoryResult.EpisodeRange(start, end);
  }

  /**
   * 계약 원문을 그대로 나른다.
   *
   * <p>읽지 못하면 예외가 그대로 올라간다 — 형태가 바뀌었다는 뜻이고, 그때 «빈 값»으로 접으면 화면은 단계가 하나도 안 돌았다고 그린다. 조용히 틀린 그림보다 시끄러운
   * 실패가 낫다.
   */
  private JsonNode readJson(String json) {
    return json == null ? null : objectMapper.readTree(json);
  }

  /** 수집 채널 스위치 — 계약 표기를 API 어휘로 옮긴다. 누락 키는 비운 채 둔다(어댑터 기본값이라는 뜻이다). */
  private SourceToggles sourceToggles(String json) {
    JsonNode node = readJson(json);
    if (node == null || !node.isObject()) {
      return null;
    }
    return new SourceToggles(booleanOrNull(node, "subs"), booleanOrNull(node, "anilist_image"));
  }

  /** 시즌별 외부 식별자 — 계약 표기를 API 어휘로 옮긴다. 배열 형태는 그대로 지킨다(단일 값으로 접으면 2기부터가 사라진다). */
  private List<AnilistMediaId> anilistMediaIds(String json) {
    JsonNode node = readJson(json);
    if (node == null || !node.isArray()) {
      return null;
    }
    List<AnilistMediaId> mediaIds = new ArrayList<>();
    for (JsonNode element : node) {
      mediaIds.add(
          new AnilistMediaId(intOrNull(element, "season"), intOrNull(element, "media_id")));
    }
    return List.copyOf(mediaIds);
  }

  private static Boolean booleanOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asBoolean();
  }

  private static Integer intOrNull(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asInt();
  }
}
