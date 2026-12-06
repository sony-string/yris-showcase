package com.yris.admin.overview.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.overview.dto.interdomain.command.CancelJobCommand;
import com.yris.admin.overview.dto.interdomain.command.CancelReviewCommand;
import com.yris.admin.overview.dto.interdomain.query.PendingCommandQuery;
import com.yris.admin.overview.dto.interdomain.result.AnimeProgressResult;
import com.yris.admin.overview.dto.interdomain.result.BlockingSignalsResult;
import com.yris.admin.overview.dto.interdomain.result.JobCancelResult;
import com.yris.admin.overview.dto.interdomain.result.JobHistoryResult;
import com.yris.admin.overview.dto.interdomain.result.PendingCommandsResult;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult;
import com.yris.admin.overview.exception.AnimeOverviewException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * 개요 탭 조회 다섯과 조작 둘의 진입점 — <strong>검증하고, 읽거나 부른다</strong>.
 *
 * <p>조회끼리 서로를 부르지 않는다. 화면이 영역별로 실패를 격리하므로 한 영역의 응답이 다른 영역의 조회에 기대면 그 격리가 무너진다.
 *
 * <p>검증을 여기서 하는 것은 슬러그를 지키기 위해서다. 형식 위반을 프레임워크에 맡기면 응답의 오류 종류가 카탈로그 밖 값으로 덮여, 화면이 사유를 고를 수 없다.
 *
 * <p>트랜잭션 경계를 직접 열지 않는다. 이 서비스가 하는 일은 조율이고, 실제 읽기와 쓰기는 파이프라인 저장소 경계를 아는 아래 셋이 연다.
 */
@Service
public class AnimeOverviewService {

  /**
   * 정규 UUID 표기만 받는다.
   *
   * <p>표준 파서는 «1-1-1-1-1» 같은 축약도 받아들여 형식 검증이 되지 않는다 — 그러면 화면이 만든 적 없는 문자열이 조회를 타고 «없는 대상»으로 돌아와,
   * 원인이 조립 실수인데 화면은 목록을 다시 받아 보라고 안내하게 된다.
   */
  private static final Pattern UUID_PATTERN =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** 사유의 상한. 감사 기록에 남는 자유 서식 값이고, 화면 입력란이 감당할 길이를 서버가 못 박는다. */
  private static final int REASON_MAX_LENGTH = 1_000;

  private final AnimeOverviewReader animeOverviewReader;
  private final PendingCommandReader pendingCommandReader;
  private final CancelContractGateway cancelContractGateway;

  public AnimeOverviewService(
      AnimeOverviewReader animeOverviewReader,
      PendingCommandReader pendingCommandReader,
      CancelContractGateway cancelContractGateway) {
    this.animeOverviewReader = animeOverviewReader;
    this.pendingCommandReader = pendingCommandReader;
    this.cancelContractGateway = cancelContractGateway;
  }

  /** 히어로 — 표시명·진행 총합·이력 건수·최근 실행. */
  public AnimeProgressResult progress(long animeId) {
    return animeOverviewReader.progress(requireAnimeId(animeId));
  }

  /** 등록 설정 카드 — 등록 표면 그대로. */
  public RegistrationSettingsResult registration(long animeId) {
    return animeOverviewReader.registration(requireAnimeId(animeId));
  }

  /** 차단 배너 — 생성 잡을 막는 신호 2종의 건수. 둘 다 0이어도 정상 응답이다. */
  public BlockingSignalsResult blockingSignals(long animeId) {
    return animeOverviewReader.blockingSignals(requireAnimeId(animeId));
  }

  /**
   * 미소화 명령 카드 — 목록과 발주 잠금 판정.
   *
   * <p>대상 뷰를 지정하면 그 뷰의 명령만 남는다. 지정한 뷰가 경로의 작품과 다르면 빈 목록이다 — 거절이 아니라 «그 작품에는 그 뷰의 명령이 없다»가 답이다.
   */
  public PendingCommandsResult pendingCommands(PendingCommandQuery query) {
    return pendingCommandReader.pendingCommands(
        requireAnimeId(query.animeId()), viewKey(query.viewKey()));
  }

  /** 실행 이력 — 그 작품의 잡 전량, 발주 시각 역순. */
  public JobHistoryResult jobs(long animeId) {
    return animeOverviewReader.jobs(requireAnimeId(animeId));
  }

  /**
   * 잡 취소를 요청한다 — 응답은 접수 스탬프다.
   *
   * <p>사유는 선택이다. 도는 잡을 급히 세워야 하는 조작이라 한 단계를 더 끼우지 않는다.
   */
  public JobCancelResult cancelJob(CancelJobCommand command) {
    UUID jobId = identifier(command.jobId(), "jobId");
    String reason = optionalReason(command.reason());
    return cancelContractGateway.requestJobCancel(jobId, reason, command.actorName());
  }

  /**
   * 미소화 명령을 회수한다.
   *
   * <p>사유가 필수다 — 검수자가 내린 판정을 되돌리는 조작이라 «왜 되돌렸나»가 기록에 남아야 한다.
   */
  public void cancelReviewCommand(CancelReviewCommand command) {
    UUID commandId = identifier(command.commandId(), "commandId");
    String reason = requiredReason(command.reason());
    cancelContractGateway.cancelReviewCommand(commandId, reason, command.actorName());
  }

  /**
   * 경로 식별자가 양수인가.
   *
   * <p>«없는 작품»으로 접지 않는다. 실제 원인이 호출 조립이면 화면이 목록을 다시 받아도 아무것도 고쳐지지 않는다.
   */
  private static long requireAnimeId(long animeId) {
    if (animeId <= 0) {
      throw AnimeOverviewException.invalidRequest(
          "animeId must be a positive integer: %d".formatted(animeId));
    }
    return animeId;
  }

  /** 대상 뷰 좁히기 값 — 없으면 좁히지 않는다. 형식 위반은 조회 파라미터 위반으로 접힌다. */
  private static ViewKey viewKey(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return ViewKey.parse(raw);
    } catch (IllegalArgumentException exception) {
      throw AnimeOverviewException.invalidQuery(exception.getMessage());
    }
  }

  private static UUID identifier(String raw, String field) {
    if (raw == null || !UUID_PATTERN.matcher(raw).matches()) {
      throw AnimeOverviewException.invalidRequest("%s must be a UUID: %s".formatted(field, raw));
    }
    return UUID.fromString(raw);
  }

  /** 선택 사유 — 없으면 없는 대로 통과시키고, 있으면 상한만 본다. */
  private static String optionalReason(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    return withinLimit(raw.trim());
  }

  /** 필수 사유 — 트림 후 비면 «적지 않은 것»이다. 공백만 넣어 필수를 우회하는 길을 남기지 않는다. */
  private static String requiredReason(String raw) {
    if (raw == null || raw.isBlank()) {
      throw AnimeOverviewException.invalidRequest("reason is required");
    }
    return withinLimit(raw.trim());
  }

  private static String withinLimit(String reason) {
    if (reason.length() > REASON_MAX_LENGTH) {
      throw AnimeOverviewException.invalidRequest(
          "reason must be at most %d characters: %d".formatted(REASON_MAX_LENGTH, reason.length()));
    }
    return reason;
  }
}
