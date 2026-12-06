package com.yris.admin.job.service;

import com.yris.admin.common.pipeline.PipelineJobLaunch;
import com.yris.admin.common.pipeline.PipelineJobLaunchException;
import com.yris.admin.common.pipeline.PipelineJobLauncher;
import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand;
import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand.EpisodeRangeInput;
import com.yris.admin.job.dto.interdomain.result.RegisteredAnimeResult;
import com.yris.admin.job.exception.AnimeJobException;
import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import org.springframework.web.ErrorResponseException;

/**
 * 등록 작품 목록 조회와 잡 발주.
 *
 * <p><strong>검증 순서가 계약이다</strong>: 형식 → 부재 → 적격 → 활성 잡 → 시작 상한(증분 명시는 성공 이력 포함, 「사실만 반영」은 성공 이력·열린
 * 원천 사실 명령 수). 첫 위반에서 즉시 거절하고 뒤 단계를 실행하지 않는다 — 순서가 흔들리면 같은 요청이 상황에 따라 다른 슬러그를 받고, 화면은 어느 사유를 표시할지
 * 정하지 못한다. 부재를 적격보다 앞에 두는 것은 «없는 작품이 부적격인가»라는 답할 수 없는 판정을 만들지 않기 위해서다.
 *
 * <p><strong>이 클래스에는 트랜잭션 경계가 없다.</strong> 검증 재료는 읽기 전용 조회가 읽고({@link RegisteredAnimeReader} — 보통 한
 * 번, 「사실만 반영」은 열린 원천 사실 명령 수를 한 번 더), 발주는 DB 쓰기가 아니라 실행 기반 호출이다 — 그 호출을 트랜잭션 안에 넣으면 묶을 자원도 없이
 * «원자적이다»라는 거짓 신호만 남는다. 두 읽기 사이의 어긋남은 파이프라인이 실행 때 다시 본다.
 *
 * <p>검증 통과와 발주 사이의 경합은 방어하지 않는다. 작품당 활성 잡 1의 최종 권위는 파이프라인의 부분 유니크 제약이고, 늦은 태스크는 그 제약에 걸려 스스로 종료된다 —
 * 여기 검증은 사람에게 사유를 말해 주는 선차단이다.
 */
@Service
public class AnimeJobService {

  /** 정규 UUID 표기만 받는다 — {@code UUID.fromString}은 «1-1-1-1-1» 같은 축약도 받아들여 형식 검증이 되지 않는다. */
  private static final Pattern UUID_PATTERN =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  private static final Logger LOG = LoggerFactory.getLogger(AnimeJobService.class);

  /** 증분 명시 발주가 구간을 생략했을 때의 시작 — 만든 회차 전부를 다시 접는다. */
  private static final int FIRST_EPISODE = 1;

  private final RegisteredAnimeReader registeredAnimeReader;
  private final PipelineJobLauncher pipelineJobLauncher;

  public AnimeJobService(
      RegisteredAnimeReader registeredAnimeReader, PipelineJobLauncher pipelineJobLauncher) {
    this.registeredAnimeReader = registeredAnimeReader;
    this.pipelineJobLauncher = pipelineJobLauncher;
  }

  /** 등록 작품 전량 — 폼이 이 조회 하나로 선다. 0건도 정상이라 빈 목록을 낸다. */
  public List<RegisteredAnimeResult> listRegistered() {
    return registeredAnimeReader.findAll();
  }

  /**
   * 잡을 발주한다.
   *
   * <p>검증을 통과하면 유형을 판별해 파라미터를 조립하고 실행 기반에 넘긴다. 접수만 확인하고 끝나는 것은 잡이 그때부터 비동기로 만들어져 응답 시점에 식별자가 없기
   * 때문이다.
   */
  public void launch(LaunchJobCommand command) {
    PipelineJobLaunch.EpisodeRange requestedRange = validateFormat(command);

    RegisteredAnimeResult anime =
        registeredAnimeReader
            .find(command.animeId())
            .orElseThrow(() -> AnimeJobException.notFound(command.animeId()));

    if (anime.ineligible()) {
      throw AnimeJobException.animeIneligible(
          "anime %d is not eligible: %s"
              .formatted(
                  anime.animeId(),
                  anime.withdrawn() ? "withdrawn" : String.join(", ", anime.incompleteReasons())));
    }
    if (anime.hasActiveJob()) {
      throw AnimeJobException.activeJobExists(anime.animeId());
    }
    if (JobTypeResolver.FACT_APPLY.equals(command.jobType())) {
      dispatch(factApply(command, anime));
      return;
    }
    if (command.jobType() != null) {
      dispatch(explicitIncremental(command, requestedRange, anime));
      return;
    }
    requireWithinUpperBound(requestedRange, anime);

    String jobType =
        JobTypeResolver.resolve(
            requestedRange == null ? null : requestedRange.start(), anime.progressedThrough());
    dispatch(
        new PipelineJobLaunch(
            jobType,
            anime.animeId(),
            requestedRange,
            command.commandScope(),
            command.requestedBy()));
  }

  /**
   * 증분을 명시한 발주 — 유형 판별을 건너뛴다.
   *
   * <p>이 경로가 따로 있는 것은 판별식이 표현하지 못하는 증분이 있어서다. 개요 탭의 반영 실행은 «이미 만든 회차를 다시 접으며 쌓인 검수 명령을 소화하는» 잡인데,
   * 구간을 생략하면 파이프라인이 끝을 소스 최신으로 잡아 아직 만들지 않은 뒤 회차까지 만들고, 1화부터를 지정하면 판별식이 온보딩으로 돌려 명령이 소화되지 않는다 —
   * 파이프라인은 증분 잡에서만 명령을 소화한다.
   *
   * <p>구간을 생략하면 1화~진행 총합으로 고정한다. 끝을 서버가 정하는 것은 그 값이 발주 시점의 사실이어야 해서다 — 화면이 폴링으로 들고 있던 값은 한 박자 늦을 수
   * 있다. 이미 만든 회차는 파이프라인이 산출물 존재로 건너뛰므로 1화부터 다시 훑어도 새 생성 비용이 들지 않는다.
   *
   * <p>성공 이력이 없으면 거절한다. 다시 접을 회차가 없고, 파이프라인도 이 상태의 증분을 «온보딩 미완»으로 거부한다 — 그 거부는 실패한 잡 행으로만 남아, 여기서
   * 사유를 말해 주는 편이 낫다.
   */
  private static PipelineJobLaunch explicitIncremental(
      LaunchJobCommand command,
      PipelineJobLaunch.EpisodeRange requestedRange,
      RegisteredAnimeResult anime) {
    if (anime.progressedThrough() == null) {
      throw AnimeJobException.invalidEpisodeRange(
          "anime %d has no succeeded job — an incremental job has nothing to refold"
              .formatted(anime.animeId()));
    }
    requireWithinUpperBound(requestedRange, anime);
    PipelineJobLaunch.EpisodeRange range =
        requestedRange != null
            ? requestedRange
            : new PipelineJobLaunch.EpisodeRange(FIRST_EPISODE, anime.progressedThrough());
    return new PipelineJobLaunch(
        JobTypeResolver.INCREMENTAL,
        anime.animeId(),
        range,
        command.commandScope(),
        command.requestedBy());
  }

  /**
   * 「사실만 반영」 — 열린 원천 사실 명령만 소화하는 잡.
   *
   * <p>성공 이력이 없거나 열린 원천 사실 명령이 없으면 거절한다. 소화할 것이 없는 잡은 돌아도 기록만 남기고, 성공 이력 없는 작품에는 고칠 사실이 아직 없다 — 둘 다
   * «반영할 명령이 없다»로 같은 사유다. 상한 검사는 없다(구간을 받지 않는다).
   */
  private PipelineJobLaunch factApply(LaunchJobCommand command, RegisteredAnimeResult anime) {
    if (anime.progressedThrough() == null) {
      throw AnimeJobException.noPendingFactCommands(
          "anime %d has no succeeded job — there is no fact to apply corrections to"
              .formatted(anime.animeId()));
    }
    if (registeredAnimeReader.openSourceFactCommandCount(anime.animeId()) == 0) {
      throw AnimeJobException.noPendingFactCommands(
          "anime %d has no open source fact command".formatted(anime.animeId()));
    }
    return new PipelineJobLaunch(
        JobTypeResolver.FACT_APPLY, anime.animeId(), null, List.of(), command.requestedBy());
  }

  /**
   * 형식 검증 — 경로, 명시 유형, 명령 범위, 회차 구간 순이다.
   *
   * <p>경로가 먼저인 것은 그것이 «어느 작품에 대한 요청인가»를 정하기 때문이고, 명령 범위가 회차 구간보다 앞인 것은 둘 다 본문이지만 본문 형식 슬러그가 회차 구간
   * 슬러그보다 넓은 판정이기 때문이다. 두 위반이 함께 있는 요청에서 어느 슬러그가 나가는지가 이 순서로 정해진다.
   *
   * @return 정규화된 회차 구간. 요청이 구간을 생략하면 {@code null}
   */
  private static PipelineJobLaunch.EpisodeRange validateFormat(LaunchJobCommand command) {
    if (command.animeId() <= 0) {
      throw AnimeJobException.invalidRequest(
          "animeId must be a positive integer: %d".formatted(command.animeId()));
    }
    if (command.jobType() != null
        && !JobTypeResolver.INCREMENTAL.equals(command.jobType())
        && !JobTypeResolver.FACT_APPLY.equals(command.jobType())) {
      throw AnimeJobException.invalidRequest(
          "jobType must be '%s' or '%s' when given: %s"
              .formatted(
                  JobTypeResolver.INCREMENTAL, JobTypeResolver.FACT_APPLY, command.jobType()));
    }
    // 「사실만 반영」은 소화 대상이 그 작품의 열린 원천 사실 명령 전부라 구간·범위를 받지 않는다 — 범위 원소의 형식보다 먼저 거절한다.
    if (JobTypeResolver.FACT_APPLY.equals(command.jobType())
        && (command.episodeRange() != null || !command.commandScope().isEmpty())) {
      throw AnimeJobException.invalidRequest(
          "jobType '%s' takes neither episodeRange nor commandScope"
              .formatted(JobTypeResolver.FACT_APPLY));
    }
    for (String commandId : command.commandScope()) {
      if (commandId == null || !UUID_PATTERN.matcher(commandId).matches()) {
        throw AnimeJobException.invalidRequest(
            "commandScope must contain UUIDs: %s".formatted(commandId));
      }
    }
    return episodeRange(command.episodeRange());
  }

  /**
   * 회차 구간 정규화 — 없으면 없는 대로 통과시킨다.
   *
   * <p>실존·소속 대조는 하지 않는다. 명령 범위의 원소가 이미 소화됐거나 취소됐어도 발주는 성립하고, 그 원소만 파이프라인 소화에서 자연히 빠진다 — 어드민이 목록을 받은
   * 시점과 실행 시점 사이의 변화를 서버가 막으면 정상 발주가 이유 없이 거절된다.
   */
  private static PipelineJobLaunch.EpisodeRange episodeRange(EpisodeRangeInput input) {
    if (input == null) {
      return null;
    }
    int start = episodeNumber(input.start(), "start");
    int end = episodeNumber(input.end(), "end");
    if (start > end) {
      throw AnimeJobException.invalidEpisodeRange(
          "episodeRange start must not be greater than end: %d-%d".formatted(start, end));
    }
    return new PipelineJobLaunch.EpisodeRange(start, end);
  }

  /** 회차 번호 하나 — 정수이고 1 이상이어야 한다. 소수점이 붙은 값은 잘라서 받지 않고 거절한다. */
  private static int episodeNumber(BigDecimal value, String field) {
    if (value == null) {
      throw AnimeJobException.invalidEpisodeRange("episodeRange %s is required".formatted(field));
    }
    int number;
    try {
      number = value.intValueExact();
    } catch (ArithmeticException exception) {
      throw AnimeJobException.invalidEpisodeRange(
          "episodeRange %s must be an integer: %s".formatted(field, value.toPlainString()));
    }
    if (number < 1) {
      throw AnimeJobException.invalidEpisodeRange(
          "episodeRange %s must be at least 1: %d".formatted(field, number));
    }
    return number;
  }

  /**
   * 시작 상한 — 만들어 둔 마지막 회차의 <strong>다음</strong>까지만 허용한다.
   *
   * <p>넘기면 만들지 않은 회차를 건너뛴 발주가 성립한다. 성공 이력이 없는 작품의 상한은 1이므로 그 작품에 2화부터를 요청하면 여기서 걸린다. 검증 권위는 화면이고
   * 이것은 화면 밖 경로(조립 버그·직접 호출)를 막는 최후 방어다 — 파이프라인은 이 상한을 보지 않는다.
   */
  private static void requireWithinUpperBound(
      PipelineJobLaunch.EpisodeRange requestedRange, RegisteredAnimeResult anime) {
    if (requestedRange == null) {
      return;
    }
    int upperBound = (anime.progressedThrough() == null ? 0 : anime.progressedThrough()) + 1;
    if (requestedRange.start() > upperBound) {
      throw AnimeJobException.invalidEpisodeRange(
          "episodeRange start %d exceeds the next unmade episode %d"
              .formatted(requestedRange.start(), upperBound));
    }
  }

  /**
   * 실행 기반에 넘긴다 — 실패는 <strong>슬러그 없는 5xx</strong>다.
   *
   * <p>오류 카탈로그의 슬러그는 «요청을 고치면 되는 실패»(4xx)의 분기 기준이다. 접수 실패는 요청의 잘못이 아니라 이쪽 사정이라 그 카탈로그에 자리가 없고, 화면이
   * 할 일도 분기가 아니라 «잔류하고 사유 표시»뿐이다. 접수가 안 됐으면 잡도 없으므로 사람이 그대로 다시 태우면 된다.
   */
  private void dispatch(PipelineJobLaunch launch) {
    try {
      pipelineJobLauncher.launch(launch);
    } catch (PipelineJobLaunchException exception) {
      LOG.error(
          "잡 발주가 접수되지 않았다 — 잡이 만들어지지 않았으므로 재시도가 안전하다. animeId={}", launch.animeId(), exception);
      throw new ErrorResponseException(
          HttpStatus.BAD_GATEWAY,
          ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage()),
          exception);
    }
  }
}
