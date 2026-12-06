package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchschedule.service.SupervisorSnapshot.Bot;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 편성 실행의 판정 — 편성·차지 행·감독 목록을 보고 편성마다 할 일 하나를 정한다. 부르는 것이 없다(순수 함수).
 *
 * <p>판정 표(위에서 아래로 처음 맞는 줄):
 *
 * <ul>
 *   <li><b>차지 없음</b> — 문이 열렸으면({@code startsAt − 앞당김 ≤ 지금 < endsAt}) {@link Decision#OPEN}, 아니면 없음.
 *   <li><b>끝난 차지</b> — 없음.
 *   <li><b>봇이 돎</b>({@code OPENING}·{@code RUNNING}) — 끝 시각 + {@value #OVERTIME_MINUTES}분이 지났으면
 *       {@link Decision#STOP_AND_DELETE}, 아니면 없음.
 *   <li><b>봇이 꺼짐</b>({@code OFF}) — 마지막 화를 마쳤거나({@code FINAL_EPISODE_ENDED}) 끝 시각이 지났으면 {@link
 *       Decision#DELETE}. 운영자가 껐으면({@code ADMIN}) 없음(되살리지 않는다). 그 밖 사유는 띄우기 갈래.
 *   <li><b>봇이 목록에 없음</b>(만든 적 없음·만들기 실패·사라짐) — 차지가 고른 계정을 쥔 이 편성 봇이 있으면 {@link Decision#ADOPT} (만들기
 *       응답만 잃음). 끝 시각이 지났으면 {@link Decision#FINISH}. 적어 둔 봇이 같은 감독 부팅에서 사라졌으면 누가 지운 것이라 {@link
 *       Decision#FINISH}. 그 밖(감독이 다시 떴음·만들기 실패)은 띄우기 갈래.
 *   <li><b>띄우기 갈래</b> — 막 차지했으면 {@link Decision#HOLD}, 횟수를 다 썼으면 {@link Decision#GIVE_UP}, 아니면 봇을 한
 *       번도 적지 못했으면 {@link Decision#RETRY}, 적은 봇이 죽었거나 사라졌으면 {@link Decision#REVIVE}.
 * </ul>
 *
 * <p>감독 목록에 번호·계정을 못 읽은 봇이 있으면 「봇이 목록에 없음」을 판정하지 않는다({@link Decision#HOLD}) — 그 봇이 이 편성 봇일 수 있다.
 */
final class ScheduleDispatchPlanner {

  /** 한 편성의 차지 횟수 상한 — 처음 띄우기와 다시 시도·되살리기를 합친 수. */
  static final int MAX_ATTEMPTS = 5;

  /**
   * 막 차지한 행을 다른 태스크가 가로채지 않는 시간. 한 번의 띄우기(감독 목록·core 첫 RT·감독 추가, 각각 연결 1초·읽기 3초)가 이 안에 끝난다. 실행은
   * 5초마다지만 실패한 띄우기의 다시 시도·되살리기도 이 시간이 지나야 하므로, 감독·core가 죽어 있어도 한 편성의 다시 시도는 40초에 한 번이다.
   */
  static final Duration CLAIM_LEASE = Duration.ofSeconds(40);

  static final long OVERTIME_MINUTES = 30;

  /** 끝 시각이 지나고도 봇이 돌면 이만큼 더 기다린 뒤 끈다 — 마지막 화가 러닝타임보다 조금 길게 도는 몫. */
  static final Duration OVERTIME = Duration.ofMinutes(OVERTIME_MINUTES);

  static final String END_ADMIN = "ADMIN";
  static final String END_FINAL_EPISODE = "FINAL_EPISODE_ENDED";

  private ScheduleDispatchPlanner() {}

  /** 편성 하나의 할 일. */
  enum Decision {
    /** 할 일 없음. */
    NONE,
    /** 다른 태스크가 막 차지했거나 판정 재료가 모자라다 — 다음 실행에 다시 본다. */
    HOLD,
    /** 처음 띄우기 — 차지 INSERT 뒤 봇 추가. */
    OPEN,
    /** 만들기 응답을 잃었던 봇을 차지 행에 적는다. */
    ADOPT,
    /** 지난 띄우기가 실패했다 — 다시 차지하고 봇 추가. */
    RETRY,
    /** 봇이 죽었거나 감독이 다시 떴다 — 다시 차지하고 꺼진 옛 봇을 지운 뒤 새 봇 추가. */
    REVIVE,
    /** 끝 시각 + 30분이 지나도 돈다 — 끄고 지운 뒤 끝. */
    STOP_AND_DELETE,
    /** 꺼진 봇을 지운 뒤 끝. */
    DELETE,
    /** 지울 봇이 없다 — 끝만. */
    FINISH,
    /** 차지 횟수를 다 썼다 — 꺼진 봇이 있으면 지우고 끝(WARN). */
    GIVE_UP
  }

  /**
   * 편성 하나의 판정과 그 재료.
   *
   * @param slot 편성 — 편성 행이 사라졌거나 취소됐으면 null(끝난 것으로 본다)
   * @param claim 차지 행 — 없으면 null
   * @param bot 판정이 가리키는 감독 봇 — 없으면 null
   */
  record Step(Decision decision, UUID slotId, DispatchSlot slot, DispatchClaim claim, Bot bot) {

    /** 계정을 돌려주는 정리 — 같은 실행의 띄우기보다 먼저 한다. */
    boolean cleanup() {
      return switch (decision) {
        case STOP_AND_DELETE, DELETE, FINISH, GIVE_UP -> true;
        default -> false;
      };
    }
  }

  /**
   * 이번 실행의 할 일 — 정리 먼저, 그다음 시작 시각 순. {@link Decision#NONE}·{@link Decision#HOLD}는 뺀다.
   *
   * @param slots 문이 열린 편성과 끝나지 않은 차지의 편성
   * @param claims 편성 ID별 차지 행
   */
  static List<Step> plan(
      Instant now,
      Duration openLead,
      Collection<DispatchSlot> slots,
      Map<UUID, DispatchClaim> claims,
      SupervisorSnapshot supervisor) {
    List<Step> steps = new ArrayList<>();
    for (DispatchSlot slot : slots) {
      steps.add(decide(now, openLead, slot, claims.get(slot.id()), supervisor));
    }
    for (DispatchClaim claim : claims.values()) {
      boolean seen = slots.stream().anyMatch(slot -> slot.id().equals(claim.slotId()));
      if (!seen) {
        steps.add(decide(now, openLead, null, claim, supervisor));
      }
    }
    return steps.stream()
        .filter(step -> step.decision() != Decision.NONE && step.decision() != Decision.HOLD)
        .sorted(
            Comparator.comparing((Step step) -> !step.cleanup())
                .thenComparing(step -> step.slot() == null ? Instant.MIN : step.slot().startsAt()))
        .toList();
  }

  /**
   * 편성 하나 — 판정 표는 클래스 설명.
   *
   * @param slot 편성 — 차지 행만 남고 편성 행이 사라졌거나 취소됐으면 null
   * @param claim 차지 행 — 없으면 null
   */
  static Step decide(
      Instant now,
      Duration openLead,
      DispatchSlot slot,
      DispatchClaim claim,
      SupervisorSnapshot supervisor) {
    UUID slotId = slot != null ? slot.id() : claim.slotId();
    if (claim == null) {
      boolean open = slot != null && slot.open(now, openLead);
      return step(open ? Decision.OPEN : Decision.NONE, slot, null, null);
    }
    if (claim.finished()) {
      return step(Decision.NONE, slotId, slot, claim, null);
    }
    boolean ended = slot == null || slot.ended(now);
    Optional<Bot> bot = claim.botId() == null ? Optional.empty() : supervisor.bot(claim.botId());
    if (bot.isEmpty()) {
      return withoutBot(now, ended, slot, claim, supervisor);
    }
    Bot found = bot.get();
    if (found.active()) {
      boolean overtime = slot == null || !now.isBefore(slot.endsAt().plus(OVERTIME));
      return step(overtime ? Decision.STOP_AND_DELETE : Decision.NONE, slotId, slot, claim, found);
    }
    if (!found.off()) {
      // 상태를 못 읽었다 — 다음 실행에 다시 본다.
      return step(Decision.HOLD, slotId, slot, claim, found);
    }
    if (END_FINAL_EPISODE.equals(found.endReason()) || ended) {
      return step(Decision.DELETE, slotId, slot, claim, found);
    }
    if (END_ADMIN.equals(found.endReason())) {
      return step(Decision.NONE, slotId, slot, claim, found);
    }
    return revival(now, slot, claim, found);
  }

  /**
   * 차지 행의 봇이 감독 목록에 없다(만든 적 없음·만들기 실패·사라짐) — 되찾기·끝·다시 띄우기.
   *
   * <p>되찾기: 차지가 고른 계정을 쥔 봇이 목록에 있고 그 봇의 편성이 이 편성이면, 만들기 응답만 잃은 이 편성 봇이다. 편성 칸이 없는 봇은 운영자가 손으로 띄운
   * 봇이라 되찾지 않는다(되찾으면 끝 시각 뒤 그 봇을 끄고 지운다).
   */
  private static Step withoutBot(
      Instant now,
      boolean ended,
      DispatchSlot slot,
      DispatchClaim claim,
      SupervisorSnapshot supervisor) {
    UUID slotId = claim.slotId();
    if (claim.accountUid() != null) {
      Optional<Bot> lost =
          supervisor
              .botOfAccount(claim.accountUid())
              .filter(bot -> slotId.equals(bot.scheduleSlotId()));
      if (lost.isPresent()) {
        return step(Decision.ADOPT, slotId, slot, claim, lost.get());
      }
    }
    if (ended) {
      return step(Decision.FINISH, slotId, slot, claim, null);
    }
    if (!supervisor.complete()) {
      return step(Decision.HOLD, slotId, slot, claim, null);
    }
    if (claim.botId() != null
        && claim.instanceId() != null
        && claim.instanceId().equals(supervisor.instanceId())) {
      // 같은 감독 부팅에서 사라졌다 — 운영자가 끄고 지웠다. 되살리지 않는다.
      return step(Decision.FINISH, slotId, slot, claim, null);
    }
    return revival(now, slot, claim, null);
  }

  /** 되살림 갈래 — 끝 시각 전이고 운영자가 끄지 않았다. */
  private static Step revival(Instant now, DispatchSlot slot, DispatchClaim claim, Bot bot) {
    if (leased(now, claim)) {
      return step(Decision.HOLD, claim.slotId(), slot, claim, bot);
    }
    if (claim.attempt() >= MAX_ATTEMPTS) {
      return step(Decision.GIVE_UP, claim.slotId(), slot, claim, bot);
    }
    // 봇을 한 번도 적지 못했으면 다시 시도, 적은 봇이 죽었거나 사라졌으면 되살리기 — 띄우는 길은 같다.
    Decision decision = claim.botId() == null ? Decision.RETRY : Decision.REVIVE;
    return step(decision, claim.slotId(), slot, claim, bot);
  }

  /** 막 차지한 행인가 — 다른 태스크가 지금 띄우는 중일 수 있다. */
  static boolean leased(Instant now, DispatchClaim claim) {
    return claim.updatedAt().isAfter(now.minus(CLAIM_LEASE));
  }

  /**
   * 띄울 계정 — 지우지 않은 시스템 계정 중 감독의 어느 봇에도 묶이지 않았고 이번 실행에서 아직 쓰지 않은 첫 계정.
   *
   * @param accounts 지우지 않은 시스템 계정, 고르는 순서대로
   * @param unavailable 묶인 계정과 이번 실행에서 쓴 계정
   */
  static Optional<UUID> pickAccount(List<UUID> accounts, Set<UUID> unavailable) {
    return accounts.stream().filter(uid -> !unavailable.contains(uid)).findFirst();
  }

  private static Step step(Decision decision, DispatchSlot slot, DispatchClaim claim, Bot bot) {
    return new Step(decision, slot.id(), slot, claim, bot);
  }

  private static Step step(
      Decision decision, UUID slotId, DispatchSlot slot, DispatchClaim claim, Bot bot) {
    return new Step(decision, slotId, slot, claim, bot);
  }
}
