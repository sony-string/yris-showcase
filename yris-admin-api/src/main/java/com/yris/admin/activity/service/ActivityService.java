package com.yris.admin.activity.service;

import com.yris.admin.activity.dto.interdomain.query.CommandActivityQuery;
import com.yris.admin.activity.dto.interdomain.query.TransitionActivityQuery;
import com.yris.admin.activity.dto.interdomain.result.CommandActivityPageResult;
import com.yris.admin.activity.dto.interdomain.result.TransitionActivityPageResult;
import com.yris.admin.activity.service.ActivityContractGateway.CommandPage;
import com.yris.admin.activity.service.ActivityContractGateway.Criteria;
import com.yris.admin.activity.service.ActivityContractGateway.TransitionCriteria;
import com.yris.admin.activity.service.ActivityContractGateway.TransitionPage;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.CommandActivityRow;
import com.yris.admin.crossdb.guidegen.repository.ViewTransitionViewRepository.TransitionRow;
import com.yris.admin.overview.service.TargetLabelAssembler;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * 활동 기록의 명령 축 — 파라미터를 판정하고, 계약이 낸 페이지에 행마다 대상 라벨을 붙인다.
 *
 * <p><strong>필터·정렬·페이징·계수는 전부 조회가 한다</strong>(ARCH-FDH-144 §6 LD-1). 이 탭은 상한 없는 추가 전용 이력이라 전량을 받아
 * 화면에서 거르는 형제 탭의 방식을 쓰지 않는다 — 여기서 하는 계산은 받은 20행 위의 라벨 조립뿐이다.
 *
 * <p><strong>대상 라벨은 개요 탭의 조립기를 그대로 부른다</strong>(§6 LD-2). 같은 명령이 개요 카드와 활동 기록에서 다른 이름으로 불리지 않게 하려는
 * 것이고, 라벨 재료(영어 원 표면·플랫폼)는 페이지 행과 함께 한 번에 읽었다 — 행마다 조회하면 페이징의 이득이 사라진다.
 */
@Service
public class ActivityService {

  private final ActivityContractGateway contractGateway;
  private final TargetLabelAssembler targetLabelAssembler;

  public ActivityService(
      ActivityContractGateway contractGateway, TargetLabelAssembler targetLabelAssembler) {
    this.contractGateway = contractGateway;
    this.targetLabelAssembler = targetLabelAssembler;
  }

  /**
   * 명령 기록 한 페이지.
   *
   * <p>범위 밖 페이지는 거절이 아니라 빈 목록과 실제 전체 건수다 — 전체 건수는 요청마다 달라지는 값이라 «없는 페이지»가 형식 위반이 아니다.
   *
   * @throws com.yris.admin.activity.exception.ActivityException 파라미터 위반은 {@code invalid-request},
   *     작품 부재는 {@code not-found}, 계약 장애는 {@code upstream-unavailable}
   */
  public CommandActivityPageResult commands(CommandActivityQuery query) {
    long animeId = ActivityQueryValidator.animeId(query.animeId());
    CommandGroup group = ActivityQueryValidator.group(query.group());
    String actor = ActivityQueryValidator.actor(query.actor());
    Instant from = ActivityQueryValidator.instant(query.from(), "from");
    Instant to = ActivityQueryValidator.instant(query.to(), "to");
    ActivityQueryValidator.requireOrdered(from, to);
    int page = ActivityQueryValidator.page(query.page());
    int size = ActivityQueryValidator.size(query.size());

    CommandPage found =
        contractGateway.findCommandPage(new Criteria(animeId, group, actor, from, to), page, size);

    return new CommandActivityPageResult(
        found.rows().stream().map(this::toRow).toList(),
        page,
        size,
        found.filteredCount(),
        new CommandActivityPageResult.Summary(
            found.totalCount(), found.openCount(), found.canceledCount()));
  }

  /**
   * 행 하나 — 라벨 조립에 한국어 표기를 넘기지 않는다.
   *
   * <p>활동 기록의 후 값 열이 이미 교정된 한국어 표기라, 라벨까지 한국어로 세우면 «무엇을 무엇으로»의 앞뒤가 같은 말이 된다. 영어 원 표면이 대상의 이름이다.
   */
  /**
   * 상태 전이 한 페이지 — 파라미터를 검증하고 계약 게이트웨이를 부른다. 행에 더하는 것이 없다(라벨 조인 없음 — SPEC-FDH-144-transitions §2).
   *
   * @throws ActivityException 파라미터 위반은 400, 작품 부재는 404, 계약 장애는 503
   */
  public TransitionActivityPageResult transitions(TransitionActivityQuery query) {
    long animeId = ActivityQueryValidator.animeId(query.animeId());
    TransitionGroup group = ActivityQueryValidator.transitionGroup(query.group());
    String actor = ActivityQueryValidator.actor(query.actor());
    Instant from = ActivityQueryValidator.instant(query.from(), "from");
    Instant to = ActivityQueryValidator.instant(query.to(), "to");
    ActivityQueryValidator.requireOrdered(from, to);
    int page = ActivityQueryValidator.page(query.page());
    int size = ActivityQueryValidator.size(query.size());

    TransitionPage found =
        contractGateway.findTransitionPage(
            new TransitionCriteria(animeId, group, actor, from, to), page, size);
    return new TransitionActivityPageResult(
        found.rows().stream().map(ActivityService::toRow).toList(),
        page,
        size,
        found.filteredCount(),
        new TransitionActivityPageResult.Summary(found.totalCount()));
  }

  private static TransitionActivityPageResult.Row toRow(TransitionRow row) {
    return new TransitionActivityPageResult.Row(
        row.getTransitionId(),
        row.getAnimeId(),
        row.getBoundaryN(),
        row.getLang(),
        row.getBlockType(),
        row.getVersion(),
        row.getFromStatus(),
        row.getToStatus(),
        row.getActor(),
        row.getCause(),
        row.getReason(),
        row.getOccurredAt());
  }

  private CommandActivityPageResult.Row toRow(CommandActivityRow row) {
    String targetLabel =
        targetLabelAssembler.assemble(
            new TargetLabelAssembler.LabelSource(
                row.getCommandType(),
                row.getTargetKey(),
                row.getCorrection(),
                null,
                row.getGlossarySurfaceEn(),
                row.getSongPlatform()));
    return new CommandActivityPageResult.Row(
        row.getCommandId(),
        row.getAnimeId(),
        row.getCommandType(),
        row.getTargetKey(),
        row.getCorrection(),
        row.getPrior(),
        row.getInstruction(),
        row.getReason(),
        row.getActorName(),
        row.getCreatedAt(),
        row.getFulfilled(),
        row.getFulfilledAt(),
        row.getCanceledAt(),
        row.getCanceledBy(),
        row.getCancelReason(),
        row.getActivityState(),
        targetLabel);
  }
}
