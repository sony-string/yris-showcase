package com.yris.admin.cowatchschedule.service;

import com.yris.admin.common.config.CowatchBotProperties;
import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.cowatchbot.service.BotAccountStore;
import com.yris.admin.cowatchbot.service.BotSupervisorClient;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Accepted;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CoreSystemTokenClient;
import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import com.yris.admin.cowatchbot.service.ScheduledBotSettings;
import com.yris.admin.cowatchbot.service.SystemTokenOutcome;
import com.yris.admin.cowatchschedule.service.ScheduleDispatchPlanner.Decision;
import com.yris.admin.cowatchschedule.service.ScheduleDispatchPlanner.Step;
import com.yris.admin.cowatchschedule.service.SupervisorSnapshot.Bot;
import jakarta.persistence.PersistenceException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * 같이보기 편성 실행 — 편성 시작 1시간 전({@code yris.cowatch.schedule.open-lead})에 시계 봇을 띄워 그 편성의 방을 열게 하고, 죽은 봇은
 * 편성 시간 안에서 되살리고, 끝난 봇은 지워 계정을 돌려준다(편성표 ④ — cowatch-bot#6 · FDH-382). 시작 1시간이 안 남은 때 넣은 편성은 다음 실행에
 * 바로 띄운다.
 *
 * <p><strong>5초마다 돈다.</strong> 한 번의 실행: 편성(cowatch)·차지 행(admin) 읽기 → 할 일이 없으면 끝 → 감독 {@code GET
 * /bots} → 판정({@link ScheduleDispatchPlanner}) → 편성마다 실행. 판정 표는 그 클래스 설명이다.
 *
 * <p><strong>태스크가 여럿이어도 한 편성의 봇은 한 번만 만든다.</strong> 감독을 부르기 전에 차지 행을 조건부 INSERT·UPDATE 로 잡고, 1행을 바꾼
 * 태스크만 이어 간다({@link ScheduleDispatchStore}). 계정은 차지 <em>전에</em> 고른다 — 빈 계정이 없을 때 차지 횟수를 쓰지 않게.
 *
 * <p><strong>실패는 다음 실행이 다시 한다.</strong> 감독·core·DB 호출이 실패하면 WARN 을 남기고 그 편성만 건너뛴다. 감독 설정이 비었으면 아무것도
 * 하지 않는다. 이 작업이 만든 봇(차지 행에 적은 봇)만 지운다.
 *
 * <p>트랜잭션이 없다. 읽기·쓰기 경계는 {@link ScheduleSlotReader}·{@link ScheduleDispatchStore}·{@code
 * BotAccountStore}가 스스로 선언하고, 감독·core 호출은 그 밖이다. 첫 RT 는 지역 변수로만 들고 로그에 쓰지 않는다.
 */
@Service
public class CowatchScheduleDispatchJob {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchScheduleDispatchJob.class);

  /** 실행마다 되풀이되는 WARN(읽기·감독 목록 실패, 빈 계정 없음, 설정 검사 실패)을 남기는 간격 — 그 사이엔 DEBUG. */
  static final Duration REPEATED_WARN_WINDOW = Duration.ofMinutes(1);

  private final CowatchBotProperties botProperties;
  private final CowatchScheduleProperties properties;
  private final ScheduleSlotReader slotReader;
  private final ScheduleDispatchStore store;
  private final ScheduleBotSettingsFactory settingsFactory;
  private final BotSupervisorClient supervisor;
  private final CoreSystemTokenClient coreTokenClient;
  private final BotAccountStore accountStore;
  private final ScheduleBotAudit audit;
  private final Clock clock;
  private final WarnThrottle throttle = new WarnThrottle(REPEATED_WARN_WINDOW);

  public CowatchScheduleDispatchJob(
      CowatchBotProperties botProperties,
      CowatchScheduleProperties properties,
      ScheduleSlotReader slotReader,
      ScheduleDispatchStore store,
      ScheduleBotSettingsFactory settingsFactory,
      BotSupervisorClient supervisor,
      CoreSystemTokenClient coreTokenClient,
      BotAccountStore accountStore,
      ScheduleBotAudit audit,
      Clock clock) {
    this.botProperties = botProperties;
    this.properties = properties;
    this.slotReader = slotReader;
    this.store = store;
    this.settingsFactory = settingsFactory;
    this.supervisor = supervisor;
    this.coreTokenClient = coreTokenClient;
    this.accountStore = accountStore;
    this.audit = audit;
    this.clock = clock;
  }

  /**
   * 5초마다(KST). 테스트는 cron 을 {@code -}로 끄고 이 메서드를 직접 부른다.
   *
   * @return 이번 실행의 할 일 수(판정 기준 — 실행 결과와 무관하다). 할 일이 없거나 재료를 못 읽었으면 0
   */
  @Scheduled(cron = "${yris.cowatch.schedule.dispatch.cron}", zone = "Asia/Seoul")
  public int dispatch() {
    if (!botProperties.supervisor().configured()) {
      LOG.debug("편성 실행 — 봇 서버 감독 설정이 비어 건너뛴다");
      return 0;
    }
    Instant now = clock.instant();
    List<DispatchSlot> slots;
    Map<UUID, DispatchClaim> claims;
    try {
      slots = new ArrayList<>(slotReader.open(now, properties.openLead()));
      claims = store.claims(slots.stream().map(DispatchSlot::id).toList());
      Set<UUID> missing = new HashSet<>(claims.keySet());
      slots.forEach(slot -> missing.remove(slot.id()));
      slots.addAll(slotReader.byIds(missing));
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      warnOnce("read", now, "편성 실행 — 편성·차지 읽기 실패, 다음 실행에 다시 본다. exception={}", name(exception));
      return 0;
    }
    if (slots.isEmpty() && claims.isEmpty()) {
      return 0;
    }
    Reply<BotsPage> listing = supervisor.listBots();
    if (listing.outcome() != Outcome.OK) {
      warnOnce("list", now, "편성 실행 — 봇 서버 감독 목록을 못 읽어 건너뛴다. outcome={}", listing.outcome());
      return 0;
    }
    SupervisorSnapshot snapshot = SupervisorSnapshot.of(listing.body());
    List<Step> steps =
        ScheduleDispatchPlanner.plan(now, properties.openLead(), slots, claims, snapshot);
    Run run = new Run(now, snapshot);
    for (Step step : steps) {
      try {
        execute(run, step);
      } catch (RuntimeException exception) {
        LOG.warn(
            "편성 실행 — 처리 중 실패, 다음 실행에 다시 본다. slotId={} decision={} exception={}",
            step.slotId(),
            step.decision(),
            name(exception));
      }
    }
    return steps.size();
  }

  private void execute(Run run, Step step) {
    switch (step.decision()) {
      case OPEN, RETRY, REVIVE -> launch(run, step);
      case ADOPT -> adopt(run, step);
      case STOP_AND_DELETE -> stopAndDelete(run, step);
      case DELETE -> deleteAndFinish(run, step);
      case FINISH -> finish(run, step);
      case GIVE_UP -> giveUp(run, step);
      case NONE, HOLD -> {
        // plan 이 뺀다.
      }
    }
  }

  // ─────────────────────────── 띄우기 ───────────────────────────

  /** 처음 띄우기·다시 시도·되살리기 — 설정 → 계정 고르기 → 차지 → (되살리기면) 꺼진 옛 봇 지우기 → core 첫 RT → 감독 추가 → 봇 적기 → 감사. */
  private void launch(Run run, Step step) {
    DispatchSlot slot = step.slot();
    ScheduledBotSettings settings;
    try {
      settings = settingsFactory.build(slot);
    } catch (YrisException exception) {
      warnOnce(
          "settings:" + slot.id(),
          run.now(),
          "편성 봇 설정이 검사를 지나지 못해 띄우지 않는다 — slotId={} field={} reason={}",
          slot.id(),
          exception.getProperties().get("field"),
          exception.getProperties().get("reason"));
      return;
    }
    // 되살릴 옛 봇(꺼짐)의 계정은 곧 지워 돌려받으므로 고를 수 있는 계정으로 센다.
    Bot old = step.decision() == Decision.REVIVE ? step.bot() : null;
    Optional<UUID> account = run.pickAccount(old == null ? null : old.userUid());
    if (account.isEmpty()) {
      warnOnce(
          "account:" + slot.id(),
          run.now(),
          "편성 봇에 쓸 빈 시스템 계정이 없다 — 다음 실행에 다시 본다. slotId={}",
          slot.id());
      return;
    }
    UUID accountUid = account.get();
    int attempt = owned(run, step, accountUid);
    if (attempt == 0) {
      LOG.info("편성 실행 — 다른 태스크가 먼저 차지했다. slotId={}", slot.id());
      return;
    }
    run.take(accountUid);
    // 차지한 뒤에 옛 봇을 지운다 — 지우기가 실패해도 차지 행에 옛 봇 번호가 남아 다음 실행이 다시 지운다.
    if (old != null && !removeOldBot(run, step, old)) {
      return;
    }
    String refreshToken =
        switch (coreTokenClient.issue(accountUid)) {
          case SystemTokenOutcome.Issued issued -> issued.refreshToken();
          case SystemTokenOutcome.AccountGone gone -> {
            LOG.warn("편성 봇 계정이 그사이 지워졌다 — slotId={} account={}", slot.id(), accountUid);
            yield null;
          }
          case SystemTokenOutcome.Unavailable unavailable -> {
            LOG.warn("편성 봇 첫 RT 를 못 받았다 — slotId={} reason={}", slot.id(), unavailable.reason());
            yield null;
          }
        };
    if (refreshToken == null) {
      return;
    }
    Reply<Accepted> reply =
        supervisor.createScheduledBot(accountUid, refreshToken, settings, ScheduleBotAudit.ACTOR);
    if (reply.outcome() == Outcome.ACCOUNT_IN_USE) {
      store.releaseAccount(slot.id(), attempt);
      LOG.warn("편성 봇 계정을 감독이 거절했다(이미 봇이 있음) — slotId={} account={}", slot.id(), accountUid);
      return;
    }
    if (reply.outcome() != Outcome.OK) {
      LOG.warn("편성 봇 추가 실패 — slotId={} outcome={}", slot.id(), reply.outcome());
      return;
    }
    Accepted accepted = reply.body();
    Optional<UUID> botId = SupervisorSnapshot.botIdOf(accepted.bot());
    if (botId.isEmpty()) {
      LOG.error("감독이 돌려준 편성 봇의 botId 를 읽을 수 없다 — slotId={} account={}", slot.id(), accountUid);
      return;
    }
    if (!store.recordBot(slot.id(), attempt, botId.get(), accepted.instanceId(), run.now())) {
      LOG.warn(
          "편성 봇을 만들었지만 차지 행에 적지 못했다 — slotId={} botId={} attempt={}",
          slot.id(),
          botId.get(),
          attempt);
    }
    audit.record(
        CowatchBotAuditActions.CREATE,
        slot.id(),
        botId.get(),
        accountUid,
        accepted.instanceId(),
        accepted.bot());
    LOG.info(
        "편성 봇을 띄웠다 — slotId={} botId={} decision={} attempt={} startsAt={}",
        slot.id(),
        botId.get(),
        step.decision(),
        attempt,
        slot.startsAt());
  }

  /**
   * 차지 — 처음이면 INSERT, 아니면 읽은 횟수를 조건으로 다시 차지.
   *
   * @return 차지한 횟수 — 다른 태스크가 먼저 차지했으면 0
   */
  private int owned(Run run, Step step, UUID accountUid) {
    UUID slotId = step.slotId();
    if (step.decision() == Decision.OPEN) {
      return store.claim(slotId, accountUid, run.now()) ? 1 : 0;
    }
    DispatchClaim claim = step.claim();
    boolean retaken =
        store.retake(
            slotId,
            claim.attempt(),
            accountUid,
            run.now(),
            run.now().minus(ScheduleDispatchPlanner.CLAIM_LEASE));
    return retaken ? claim.attempt() + 1 : 0;
  }

  /**
   * 되살리기 앞 — 꺼진 옛 봇을 지워 그 계정을 돌려받는다. 다른 태스크가 먼저 지웠어도(404) 이어 간다.
   *
   * @return 이어 가도 되나
   */
  private boolean removeOldBot(Run run, Step step, Bot old) {
    Reply<Accepted> reply = supervisor.deleteBot(old.botId());
    switch (reply.outcome()) {
      case OK -> {
        auditBot(CowatchBotAuditActions.DELETE, step, old, reply.body());
        run.free(old.userUid());
        return true;
      }
      case NOT_FOUND -> {
        run.free(old.userUid());
        return true;
      }
      case RUNNING -> {
        LOG.info("되살릴 편성 봇이 그사이 다시 돈다 — slotId={} botId={}", step.slotId(), old.botId());
        return false;
      }
      default -> {
        LOG.warn("꺼진 편성 봇을 지우지 못했다 — slotId={} outcome={}", step.slotId(), reply.outcome());
        return false;
      }
    }
  }

  /** 만들기 응답을 잃었던 봇을 차지 행에 적는다. 상태는 다음 실행이 본다. */
  private void adopt(Run run, Step step) {
    Bot bot = step.bot();
    if (store.recordBot(
        step.slotId(),
        step.claim().attempt(),
        bot.botId(),
        run.supervisor().instanceId(),
        run.now())) {
      LOG.info("응답을 잃었던 편성 봇을 되찾았다 — slotId={} botId={}", step.slotId(), bot.botId());
    }
  }

  // ─────────────────────────── 정리 ───────────────────────────

  /** 끝 시각 + 30분이 지나도 도는 봇 — 끄고 지운 뒤 끝. 지우기가 「아직 돎」이면 다음 실행이 다시 지운다. */
  private void stopAndDelete(Run run, Step step) {
    Bot bot = step.bot();
    Reply<Accepted> stopped = supervisor.stopBot(bot.botId());
    switch (stopped.outcome()) {
      case OK -> auditBot(CowatchBotAuditActions.STOP, step, bot, stopped.body());
      case NOT_FOUND -> {
        finish(run, step);
        return;
      }
      default -> {
        LOG.warn("편성 봇을 끄지 못했다 — slotId={} outcome={}", step.slotId(), stopped.outcome());
        return;
      }
    }
    deleteAndFinish(run, step);
  }

  /** 꺼진 봇을 지워 계정을 돌려주고 끝. 이미 없으면(404) 끝만. */
  private void deleteAndFinish(Run run, Step step) {
    Bot bot = step.bot();
    Reply<Accepted> deleted = supervisor.deleteBot(bot.botId());
    switch (deleted.outcome()) {
      case OK -> {
        auditBot(CowatchBotAuditActions.DELETE, step, bot, deleted.body());
        run.free(bot.userUid());
      }
      case NOT_FOUND -> run.free(bot.userUid());
      case RUNNING -> {
        LOG.info("편성 봇이 아직 꺼지는 중이다 — 다음 실행에 지운다. slotId={}", step.slotId());
        return;
      }
      default -> {
        LOG.warn("편성 봇을 지우지 못했다 — slotId={} outcome={}", step.slotId(), deleted.outcome());
        return;
      }
    }
    finish(run, step);
  }

  private void finish(Run run, Step step) {
    if (store.finish(step.slotId(), step.claim().attempt(), run.now())) {
      LOG.info("편성 실행 끝 — slotId={} botId={}", step.slotId(), step.claim().botId());
    }
  }

  /** 차지 횟수를 다 썼다 — 꺼진 봇이 있으면 지우고 끝. 더 띄우지 않는다. */
  private void giveUp(Run run, Step step) {
    LOG.warn(
        "편성 봇 차지 횟수({}회)를 다 써 더 띄우지 않는다 — slotId={} botId={}",
        step.claim().attempt(),
        step.slotId(),
        step.claim().botId());
    if (step.bot() != null && step.bot().off()) {
      deleteAndFinish(run, step);
      return;
    }
    finish(run, step);
  }

  private void auditBot(String action, Step step, Bot bot, Accepted accepted) {
    audit.record(
        action, step.slotId(), bot.botId(), bot.userUid(), accepted.instanceId(), accepted.bot());
  }

  /** 같은 키의 WARN 은 {@link #REPEATED_WARN_WINDOW}에 한 번 — 나머지는 DEBUG. */
  private void warnOnce(String key, Instant now, String format, Object... arguments) {
    if (throttle.allow(key, now)) {
      LOG.warn(format, arguments);
    } else {
      LOG.debug(format, arguments);
    }
  }

  private static String name(Throwable exception) {
    return exception.getClass().getSimpleName();
  }

  /** 한 번의 실행 — 지금 시각, 감독 목록, 계정 목록(필요할 때 한 번 읽음), 이번 실행에서 쓰고 돌려받은 계정. */
  private final class Run {

    private final Instant now;
    private final SupervisorSnapshot supervisor;
    private final Set<UUID> taken = new HashSet<>();
    private final Set<UUID> freed = new HashSet<>();
    private List<UUID> accounts;

    Run(Instant now, SupervisorSnapshot supervisor) {
      this.now = now;
      this.supervisor = supervisor;
    }

    Instant now() {
      return now;
    }

    SupervisorSnapshot supervisor() {
      return supervisor;
    }

    void take(UUID accountUid) {
      taken.add(accountUid);
    }

    void free(UUID accountUid) {
      freed.add(accountUid);
    }

    /**
     * 빈 계정 하나 — 감독 목록의 봇 계정을 다 읽지 못했으면 고르지 않는다(묶인 계정을 모른다). 계정 목록을 못 읽으면 비어 있다(WARN).
     *
     * @param releasing 곧 지워 돌려받을 계정 — 없으면 null
     */
    Optional<UUID> pickAccount(UUID releasing) {
      if (!supervisor.complete()) {
        LOG.warn("감독 목록에 계정을 읽을 수 없는 봇이 있어 편성 봇 계정을 고르지 않는다");
        return Optional.empty();
      }
      if (accounts == null) {
        try {
          accounts = accountStore.listActive().stream().map(BotAccountStore.Account::uid).toList();
        } catch (DataAccessException | TransactionException | PersistenceException exception) {
          LOG.warn("시스템 계정 목록 읽기 실패 — exception={}", name(exception));
          return Optional.empty();
        }
      }
      Set<UUID> unavailable = new HashSet<>(supervisor.boundAccounts());
      unavailable.removeAll(freed);
      if (releasing != null) {
        unavailable.remove(releasing);
      }
      unavailable.addAll(taken);
      return ScheduleDispatchPlanner.pickAccount(accounts, unavailable);
    }
  }
}
