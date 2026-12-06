package com.yris.admin.cowatchbot.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateBotAccountCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.DeleteBotAccountCommand;
import com.yris.admin.cowatchbot.dto.interdomain.result.BotAccountListResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.BotAccountResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotServerResult;
import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CowatchBotResponseAssembler.SupervisedBot;
import com.yris.admin.member.service.NicknameRules;
import jakarta.persistence.PersistenceException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;

/**
 * 봇 시스템 계정 API(SPEC-FDH-336-admin-be §2 · ARCH-FDH-336 §5 ① 명령 흐름) — 만들기·지우기·목록, 감독 조회로 쓰는 봇 판정,
 * 감사.
 *
 * <p><strong>트랜잭션이 없다</strong>(ARCH-FDH-307 LD-20). 계정 행 쓰기·읽기 경계는 {@link BotAccountStore}, 작품 이름은
 * {@link CowatchBotCatalogReader}가 스스로 선언한다. 감독 호출과 감사는 트랜잭션 밖이고, 감사는 계정 행이 커밋된 뒤에 남긴다 — 실패는 {@link
 * AuditRecorder}가 삼키고 카운터를 올린다.
 *
 * <p>만들기는 core·감독을 부르지 않는다(FR-11). 쓰는 봇은 감독 메모리가 정본이라(LD-5) 목록·지우기마다 감독 {@code GET /bots}를 한 번 부르고
 * 담아 두지 않는다.
 */
@Service
public class CowatchBotAccountService {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchBotAccountService.class);

  private final BotAccountStore store;
  private final BotSupervisorClient supervisor;
  private final CowatchBotResponseAssembler assembler;
  private final CowatchBotCatalogReader catalogReader;
  private final AuditRecorder auditRecorder;
  private final Clock clock;

  public CowatchBotAccountService(
      BotAccountStore store,
      BotSupervisorClient supervisor,
      CowatchBotResponseAssembler assembler,
      CowatchBotCatalogReader catalogReader,
      AuditRecorder auditRecorder,
      Clock clock) {
    this.store = store;
    this.supervisor = supervisor;
    this.assembler = assembler;
    this.catalogReader = catalogReader;
    this.auditRecorder = auditRecorder;
    this.clock = clock;
  }

  // ─────────────────────────── 목록 ───────────────────────────

  /**
   * 목록 — 계정 읽기 → 감독 {@code GET /bots} → 작품 이름. 계정 읽기가 실패하면 감독을 부르지 않는다(컨트롤러 advice 가 503).
   *
   * <p>감독을 쓸 수 없으면 모든 {@code bot}이 null 이고 작품을 읽지 않는다. 모양 검사에 걸린 봇은 빼고 ERROR 로그를 남긴다 — 그 계정은 쓰는 봇이
   * 없는 것으로 보인다. 같은 계정 봇이 둘이면 감독 순서의 첫 봇을 쓴다.
   */
  public BotAccountListResult list() {
    List<BotAccountStore.Account> accounts = store.listActive();
    Reply<BotsPage> reply = supervisor.listBots();
    if (reply.outcome() != Outcome.OK) {
      return new BotAccountListResult(
          CowatchBotServerResult.unreachable(),
          accounts.stream().map(account -> result(account, null)).toList());
    }
    BotsPage page = reply.body();
    Map<UUID, SupervisedBot> botByAccount = new LinkedHashMap<>();
    for (JsonNode node : page.bots()) {
      assembler.bot(node).ifPresent(bot -> botByAccount.putIfAbsent(bot.userUid(), bot));
    }
    List<SupervisedBot> attached =
        accounts.stream()
            .map(account -> botByAccount.get(account.uid()))
            .filter(Objects::nonNull)
            .toList();
    Map<Long, CatalogTitle> titles = titles(attached);
    List<BotAccountResult> items =
        accounts.stream()
            .map(account -> result(account, bot(botByAccount.get(account.uid()), titles)))
            .toList();
    return new BotAccountListResult(
        new CowatchBotServerResult(true, page.instanceId(), page.startedAt()), items);
  }

  /** 붙일 봇의 작품 이름 — 붙일 봇이 없으면 읽지 않는다. 읽기 실패면 이름을 비우고 ERROR(목록은 200). */
  private Map<Long, CatalogTitle> titles(List<SupervisedBot> attached) {
    if (attached.isEmpty()) {
      return Map.of();
    }
    try {
      return catalogReader.loadAll(
          attached.stream().map(bot -> bot.settings().cowatchTitleId()).distinct().toList());
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      LOG.error(
          "봇 계정 목록의 작품 이름 읽기 실패 — 이름 칸을 비운다. exception={}", exception.getClass().getSimpleName());
      return Map.of();
    }
  }

  private static BotAccountResult.Bot bot(SupervisedBot bot, Map<Long, CatalogTitle> titles) {
    if (bot == null) {
      return null;
    }
    CatalogTitle title = titles.get(bot.settings().cowatchTitleId());
    return new BotAccountResult.Bot(
        bot.botId(), bot.run().status(), title == null ? null : title.titleKo());
  }

  // ─────────────────────────── 만들기 ───────────────────────────

  /**
   * 만들기 — 본문 검사 → core 쓰기 트랜잭션(코드 발급 → uid → 두 INSERT) → 감사. 닉네임은 다듬지 않는다(SD-2).
   *
   * <p>만든 시각은 시계를 마이크로초로 자른 값이다 — 두 표와 응답이 같은 값이다(DB 정밀도).
   */
  public BotAccountResult create(CreateBotAccountCommand command) {
    String nickname = CowatchBotRequestValidator.nickname(command.body());
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    BotAccountStore.Account created = store.create(nickname, now);
    audit(BotAccountAuditActions.CREATE, created, command.actorName());
    LOG.info("봇 계정 만들기 — uid={} actor={}", created.uid(), command.actorName());
    return result(created, null);
  }

  // ─────────────────────────── 지우기 ───────────────────────────

  /**
   * 지우기 — 경로 검사 → 감독 {@code GET /bots}(그 계정 봇이 돌면 409) → 조건부 UPDATE(0행이면 404) → 감사.
   *
   * <p>감독 조회가 먼저라 없는 uid 도 감독을 쓸 수 없으면 503 이다(ARCH-FDH-336 §7).
   */
  public void delete(DeleteBotAccountCommand command) {
    UUID uid = CowatchBotRequestValidator.accountPath(command.uid());
    ensureNoRunningBot(uid);
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    BotAccountStore.Account deleted =
        store.delete(uid, now).orElseThrow(CowatchBotException::accountNotFound);
    audit(BotAccountAuditActions.DELETE, deleted, command.actorName());
    LOG.info("봇 계정 지우기 — uid={} actor={}", uid, command.actorName());
  }

  /**
   * 쓰는 봇 판정(SPEC-FDH-336-admin-be §3.4) — 봇마다 {@code userUid}를 읽고, 같은 계정 봇은 {@code run.status}도
   * 읽는다.
   *
   * <p>어느 봇이든 {@code userUid}를 못 읽거나 같은 계정 봇의 상태가 3종이 아니면 쓰기 전에 503 이다 — 판정 재료가 없다. 같은 계정 봇이 하나라도
   * {@code OPENING}·{@code RUNNING}이면 409 다.
   */
  private void ensureNoRunningBot(UUID uid) {
    Reply<BotsPage> reply = supervisor.listBots();
    if (reply.outcome() != Outcome.OK) {
      throw CowatchBotException.botServerUnavailable();
    }
    List<JsonNode> sameAccount = new ArrayList<>();
    for (JsonNode bot : reply.body().bots()) {
      Optional<UUID> owner = CowatchBotResponseAssembler.userUidOf(bot);
      if (owner.isEmpty()) {
        LOG.error(
            "봇 서버 목록에 userUid 를 읽을 수 없는 봇이 있다 — 계정 지우기 판정을 못 해 멈춘다. botId={} field=userUid",
            CowatchBotResponseAssembler.readableBotId(bot));
        throw CowatchBotException.botServerUnavailable();
      }
      if (owner.get().equals(uid)) {
        sameAccount.add(bot);
      }
    }
    boolean running = false;
    for (JsonNode bot : sameAccount) {
      String status = statusOf(bot);
      if (status == null || !CowatchBotResponseAssembler.STATUSES.contains(status)) {
        LOG.error(
            "그 계정 봇의 상태를 읽을 수 없다 — 계정 지우기 판정을 못 해 멈춘다. botId={} field=run.status",
            CowatchBotResponseAssembler.readableBotId(bot));
        throw CowatchBotException.botServerUnavailable();
      }
      running |= CowatchBotResponseAssembler.ACTIVE_STATUSES.contains(status);
    }
    if (running) {
      throw CowatchBotException.accountRunning();
    }
  }

  private static String statusOf(JsonNode bot) {
    JsonNode run = bot.get("run");
    JsonNode status = run == null || !run.isObject() ? null : run.get("status");
    return status != null && status.isString() ? status.asString() : null;
  }

  // ─────────────────────────── 공통 ───────────────────────────

  /**
   * 감사 한 줄(SPEC-FDH-336-admin-be §3.7) — 트랜잭션 밖. {@code detail}은 {@code nickname}·{@code
   * nicknameCode}(0 채움 6자리 문자열) 순서다.
   */
  private void audit(String action, BotAccountStore.Account account, String actorName) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("nickname", account.nickname());
    detail.put("nicknameCode", NicknameRules.format(account.nicknameCode()));
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            action,
            BotAccountAuditActions.TARGET_TYPE,
            account.userId(),
            account.uid().toString(),
            detail));
  }

  private static BotAccountResult result(
      BotAccountStore.Account account, BotAccountResult.Bot bot) {
    return new BotAccountResult(
        account.uid(),
        account.nickname(),
        NicknameRules.format(account.nicknameCode()),
        account.at(),
        bot);
  }
}
