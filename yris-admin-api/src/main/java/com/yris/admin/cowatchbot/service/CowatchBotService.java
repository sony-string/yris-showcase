package com.yris.admin.cowatchbot.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.cowatchbot.dto.interdomain.command.ChangeCowatchBotSettingsCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.CreateCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.DeleteCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.RunCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.command.StopCowatchBotCommand;
import com.yris.admin.cowatchbot.dto.interdomain.query.CowatchBotDetailQuery;
import com.yris.admin.cowatchbot.dto.interdomain.query.CowatchBotEventsQuery;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotDetailResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotEventsResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotListResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotServerResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotSummaryResult;
import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Accepted;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Outcome;
import com.yris.admin.cowatchbot.service.BotSupervisorClient.Reply;
import com.yris.admin.cowatchbot.service.CowatchBotResponseAssembler.Names;
import com.yris.admin.cowatchbot.service.CowatchBotResponseAssembler.SupervisedBot;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.member.service.MemberReader;
import jakarta.persistence.PersistenceException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/**
 * 같이보기 시계 봇 관리(SPEC-FDH-307-admin-be §2 · ARCH-FDH-336 §5 ① 명령 흐름) — 설정 검사, 계정 고르기, core 첫 RT, 감독
 * 중계, 감사.
 *
 * <p><strong>트랜잭션이 없다</strong>(LD-20). 외부 호출(감독·core)은 트랜잭션 밖이고, 읽기 경계는 {@link MemberReader}·{@link
 * CowatchBotCatalogReader}가 스스로 선언한다. 감사는 감독이 2xx 를 준 바로 뒤, 이름 읽기 전에 트랜잭션 밖에서 남긴다.
 *
 * <p>봇 추가·실행은 계정 읽기에서 시스템 계정만 통과시키고(없음·회원 404, 지움 422), core 내부 포트에서 첫 RT 를 한 번 받아 감독에
 * 넘긴다(SPEC-FDH-336-admin-be §3.4·§3.5). 다시 시도하지 않는다. 본문에 로그인 값 칸이 없다(LD-8).
 *
 * <p>첫 RT 는 지역 변수로만 들고, 로그·예외 메시지·감사에 쓰지 않는다(NFR-1).
 */
@Service
public class CowatchBotService {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchBotService.class);

  private final BotSupervisorClient supervisor;
  private final CoreSystemTokenClient coreTokenClient;
  private final CowatchBotSettingsValidator settingsValidator;
  private final CowatchBotCatalogReader catalogReader;
  private final CowatchBotResponseAssembler assembler;
  private final MemberReader memberReader;
  private final AuditRecorder auditRecorder;

  public CowatchBotService(
      BotSupervisorClient supervisor,
      CoreSystemTokenClient coreTokenClient,
      CowatchBotSettingsValidator settingsValidator,
      CowatchBotCatalogReader catalogReader,
      CowatchBotResponseAssembler assembler,
      MemberReader memberReader,
      AuditRecorder auditRecorder) {
    this.supervisor = supervisor;
    this.coreTokenClient = coreTokenClient;
    this.settingsValidator = settingsValidator;
    this.catalogReader = catalogReader;
    this.assembler = assembler;
    this.memberReader = memberReader;
    this.auditRecorder = auditRecorder;
  }

  // ─────────────────────────── 조회 ───────────────────────────

  /** 목록 — 감독 순서 그대로, 모양이 다른 봇은 뺀다. 감독을 쓸 수 없으면 DB 를 읽지 않는다(LD-4). */
  public CowatchBotListResult list() {
    Reply<BotsPage> reply = supervisor.listBots();
    if (reply.outcome() != Outcome.OK) {
      return new CowatchBotListResult(CowatchBotServerResult.unreachable(), null, List.of());
    }
    BotsPage page = reply.body();
    List<SupervisedBot> bots =
        page.bots().stream().map(assembler::bot).flatMap(Optional::stream).toList();
    Names names = assembler.namesForQuery(bots);
    List<CowatchBotSummaryResult> items =
        bots.stream().map(bot -> assembler.summary(bot, names)).toList();
    int runningCount = (int) bots.stream().filter(bot -> bot.run().active()).count();
    return new CowatchBotListResult(
        new CowatchBotServerResult(true, page.instanceId(), page.startedAt()), runningCount, items);
  }

  /** 상세 — 모르는 봇은 404, 모양이 다르면 503, 감독을 쓸 수 없으면 {@code botServer} 하나. */
  public CowatchBotDetailResult detail(CowatchBotDetailQuery query) {
    UUID botId = CowatchBotRequestValidator.botId(query.botId());
    Reply<BotPage> reply = supervisor.getBot(botId);
    if (reply.outcome() == Outcome.NOT_FOUND) {
      throw CowatchBotException.notFound();
    }
    if (reply.outcome() != Outcome.OK) {
      return CowatchBotDetailResult.unreachable();
    }
    BotPage page = reply.body();
    SupervisedBot bot =
        assembler.bot(page.bot()).orElseThrow(CowatchBotException::botServerUnavailable);
    return assembler.detail(
        new CowatchBotServerResult(true, page.instanceId(), page.startedAt()),
        bot,
        assembler.namesForQuery(List.of(bot)));
  }

  /** 최근 기록 — 감독 순서·칸 그대로, 모양이 다른 기록은 뺀다. 이름을 붙이지 않는다. */
  public CowatchBotEventsResult events(CowatchBotEventsQuery query) {
    UUID botId = CowatchBotRequestValidator.botId(query.botId());
    Reply<BotPage> reply = supervisor.getBot(botId);
    if (reply.outcome() == Outcome.NOT_FOUND) {
      throw CowatchBotException.notFound();
    }
    if (reply.outcome() != Outcome.OK) {
      return new CowatchBotEventsResult(CowatchBotServerResult.unreachable(), List.of());
    }
    BotPage page = reply.body();
    return new CowatchBotEventsResult(
        new CowatchBotServerResult(true, page.instanceId(), page.startedAt()),
        page.records().stream()
            .map(record -> assembler.event(botId, record))
            .flatMap(Optional::stream)
            .toList());
  }

  // ─────────────────────────── 명령 ───────────────────────────

  /**
   * 봇 추가 — 본문 형식({@code accountUid} → 설정) → 작품 읽기 → 설정 값 → 계정 읽기 → 감독 {@code GET /bots}(같은 계정 봇) →
   * core 첫 RT 1회 → 감독 {@code POST /bots} → 감사. 처음 걸린 오류 하나만 낸다.
   */
  public CowatchBotDetailResult create(CreateCowatchBotCommand command) {
    UUID accountUid = CowatchBotRequestValidator.accountUid(command.accountUid());
    BotSettings parsed = CowatchBotRequestValidator.settings(command.settings());
    // 칸이 없거나 null이면 넷플릭스다(SPEC-FDH-409-admin §3.6).
    BotSettings requested =
        parsed.provider() != null ? parsed : parsed.withProvider(Provider.NETFLIX);
    BotSettings settings =
        settingsValidator.validate(requested, catalogReader.load(requested.cowatchTitleId()));
    ensureSystemAccount(accountUid);
    ensureAccountFree(accountUid);
    String refreshToken = firstRefreshToken(accountUid);
    Accepted accepted =
        accepted(supervisor.createBot(accountUid, refreshToken, settings, command.actorName()));
    SupervisedBot bot = commandBot(accepted);
    audit(CowatchBotAuditActions.CREATE, bot, accepted, command.actorName(), Map.of());
    return commandDetail(accepted, bot);
  }

  /**
   * 실행 — 감독 {@code GET /bots/{botId}}(없음 404·돎 409) → 그 봇 계정 읽기 → core 첫 RT 1회 → 감독 {@code start} →
   * 감사. 본문 칸은 읽지 않는다. 도는 봇 수는 세지 않는다(SD-13).
   */
  public CowatchBotDetailResult run(RunCowatchBotCommand command) {
    UUID botId = CowatchBotRequestValidator.botId(command.botId());
    Reply<BotPage> current = supervisor.getBot(botId);
    if (current.outcome() == Outcome.NOT_FOUND) {
      throw CowatchBotException.notFound();
    }
    if (current.outcome() != Outcome.OK) {
      throw CowatchBotException.botServerUnavailable();
    }
    SupervisedBot before =
        assembler.bot(current.body().bot()).orElseThrow(CowatchBotException::botServerUnavailable);
    if (before.run().active()) {
      throw CowatchBotException.running();
    }
    ensureSystemAccount(before.userUid());
    String refreshToken = firstRefreshToken(before.userUid());
    Accepted accepted = accepted(supervisor.startBot(botId, refreshToken));
    SupervisedBot bot = commandBot(accepted);
    audit(CowatchBotAuditActions.RUN, bot, accepted, command.actorName(), Map.of());
    return commandDetail(accepted, bot);
  }

  /** 중지 — 감독 {@code stop} 한 번. 꺼진 봇도 같은 응답·감사다. */
  public CowatchBotDetailResult stop(StopCowatchBotCommand command) {
    UUID botId = CowatchBotRequestValidator.botId(command.botId());
    Accepted accepted = accepted(supervisor.stopBot(botId));
    SupervisedBot bot = commandBot(accepted);
    audit(CowatchBotAuditActions.STOP, bot, accepted, command.actorName(), Map.of());
    return commandDetail(accepted, bot);
  }

  /** 설정 바꾸기 — 검사 뒤 감독 {@code PUT settings}. {@code applyMode}는 바꾸지 않고 넘긴다(꺼진 봇이어도). */
  public CowatchBotDetailResult changeSettings(ChangeCowatchBotSettingsCommand command) {
    UUID botId = CowatchBotRequestValidator.botId(command.botId());
    BotSettings parsed = CowatchBotRequestValidator.settings(command.settings());
    ApplyMode applyMode = CowatchBotRequestValidator.applyMode(command.applyMode());
    Optional<CatalogTitle> catalog = catalogReader.load(parsed.cowatchTitleId());
    BotSettings settings = settingsValidator.validate(parsed, catalog);
    if (settings.provider() == null) {
      // 칸이 없으면 OTT와 무관한 검사를 먼저 지난 뒤 그 봇의 지금 OTT를 감독에서 읽어 시작 회차 검사와 감독 본문에 쓴다
      // (SPEC-FDH-409-admin §3.6, ARCH §5 ⑤).
      settings = settingsValidator.validate(settings.withProvider(currentProvider(botId)), catalog);
    }
    Accepted accepted =
        accepted(supervisor.updateSettings(botId, settings, applyMode, command.actorName()));
    SupervisedBot bot = commandBot(accepted);
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("applyMode", appliedMode(bot, applyMode));
    extra.put("configVersion", bot.configVersion());
    audit(CowatchBotAuditActions.UPDATE, bot, accepted, command.actorName(), extra);
    return commandDetail(accepted, bot);
  }

  /**
   * 그 봇의 지금 {@code settings.provider} — 감독 {@code GET /bots/{botId}}. 조회 실패는 실행({@link #run})과 같은
   * 오류다.
   */
  private Provider currentProvider(UUID botId) {
    Reply<BotPage> current = supervisor.getBot(botId);
    if (current.outcome() == Outcome.NOT_FOUND) {
      throw CowatchBotException.notFound();
    }
    if (current.outcome() != Outcome.OK) {
      throw CowatchBotException.botServerUnavailable();
    }
    return assembler
        .bot(current.body().bot())
        .orElseThrow(CowatchBotException::botServerUnavailable)
        .settings()
        .provider();
  }

  /** 지우기 — 감독 {@code DELETE}. 도는 봇은 409. 지운 봇의 설정을 감사에 남긴다. */
  public void delete(DeleteCowatchBotCommand command) {
    UUID botId = CowatchBotRequestValidator.botId(command.botId());
    Accepted accepted = accepted(supervisor.deleteBot(botId));
    SupervisedBot bot = commandBot(accepted);
    audit(CowatchBotAuditActions.DELETE, bot, accepted, command.actorName(), Map.of());
  }

  // ─────────────────────────── 단계 ───────────────────────────

  /**
   * 계정 읽기(SPEC-FDH-336-admin-be §3.4) — {@link MemberReader#findState} 한 번. 없음·회원은 404, 지운 시스템 계정은
   * 422. 읽기 실패는 그대로 던진다(컨트롤러 advice 가 503 {@code upstream-unavailable}).
   */
  private void ensureSystemAccount(UUID accountUid) {
    MemberReader.MemberState state =
        memberReader
            .findState(accountUid)
            .filter(MemberReader.MemberState::system)
            .orElseThrow(CowatchBotException::accountNotFound);
    if (state.withdrawn()) {
      throw CowatchBotException.accountDeleted();
    }
  }

  /**
   * 같은 계정 봇 검사(SPEC §3.6) — {@code GET /bots}의 봇마다 {@code userUid}만 읽는다. 못 읽는 봇이 하나라도 있으면 core 를
   * 부르기 전에 503 이다.
   */
  private void ensureAccountFree(UUID subject) {
    Reply<BotsPage> reply = supervisor.listBots();
    if (reply.outcome() != Outcome.OK) {
      throw CowatchBotException.botServerUnavailable();
    }
    List<Optional<UUID>> accounts =
        reply.body().bots().stream().map(CowatchBotResponseAssembler::userUidOf).toList();
    if (accounts.stream().anyMatch(Optional::isEmpty)) {
      LOG.error("봇 서버 목록에 userUid 를 읽을 수 없는 봇이 있다 — 같은 계정 검사를 못 해 멈춘다. field=userUid");
      throw CowatchBotException.botServerUnavailable();
    }
    if (accounts.stream().map(Optional::get).anyMatch(subject::equals)) {
      throw CowatchBotException.accountInUse();
    }
  }

  /**
   * core 첫 RT 한 번(SPEC-FDH-336-admin-be §3.5). 다시 시도하지 않는다. 받은 값은 감독에 넘긴 뒤 버린다.
   *
   * @return 시스템 계정 첫 RT
   */
  private String firstRefreshToken(UUID accountUid) {
    return switch (coreTokenClient.issue(accountUid)) {
      case SystemTokenOutcome.Issued issued -> issued.refreshToken();
      case SystemTokenOutcome.AccountGone gone -> throw CowatchBotException.accountDeleted();
      case SystemTokenOutcome.Unavailable unavailable ->
          throw CowatchBotException.upstreamUnavailable(unavailable.reason());
    };
  }

  /** 명령 202 갈래(SPEC §3.6 표). */
  private static Accepted accepted(Reply<Accepted> reply) {
    return switch (reply.outcome()) {
      case OK -> reply.body();
      case NOT_FOUND -> throw CowatchBotException.notFound();
      case RUNNING -> throw CowatchBotException.running();
      case ACCOUNT_IN_USE -> throw CowatchBotException.accountInUse();
      case UNAVAILABLE -> throw CowatchBotException.botServerUnavailable();
    };
  }

  /** 명령 응답 {@code bot} — 모양이 다르면 503(감독은 이미 처리했지만 응답을 만들 수 없다). */
  private SupervisedBot commandBot(Accepted accepted) {
    return assembler.bot(accepted.bot()).orElseThrow(CowatchBotException::botServerUnavailable);
  }

  /** 명령 응답 상세 — {@code botServer.startedAt}은 null, 이름 읽기 실패는 칸을 비운다. */
  private CowatchBotDetailResult commandDetail(Accepted accepted, SupervisedBot bot) {
    return assembler.detail(
        new CowatchBotServerResult(true, accepted.instanceId(), null),
        bot,
        assembler.namesForCommand(List.of(bot)));
  }

  /** 감사의 {@code applyMode} — 실제로 쓰일 값. 꺼진 봇은 null, 보낸 값이 null 이면 {@code NEXT_ROUND}(SPEC §3.8). */
  private static String appliedMode(SupervisedBot bot, ApplyMode requested) {
    if ("OFF".equals(bot.run().status())) {
      return null;
    }
    return (requested == null ? ApplyMode.NEXT_ROUND : requested).name();
  }

  /** 감사 한 줄(SPEC §3.8) — 트랜잭션 밖. 실패는 {@link AuditRecorder}가 삼키고 카운터를 올린다. */
  private void audit(
      String action,
      SupervisedBot bot,
      Accepted accepted,
      String actorName,
      Map<String, Object> extra) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("botId", bot.botId().toString());
    detail.put("instanceId", accepted.instanceId());
    detail.put("settings", bot.settingsRaw());
    detail.putAll(extra);
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            action,
            CowatchBotAuditActions.TARGET_TYPE,
            targetId(bot.userUid()),
            bot.userUid().toString(),
            detail));
    LOG.info("봇 명령 — action={} botId={} actor={}", action, bot.botId(), actorName);
  }

  /** 감사 대상 번호 — 봇 계정의 {@code users.id}. 행이 없거나 읽기가 실패하면 null(WARN). */
  private Long targetId(UUID userUid) {
    try {
      Optional<MemberReader.MemberState> state = memberReader.findState(userUid);
      if (state.isEmpty()) {
        LOG.warn("봇 감사 대상 계정 행이 없다 — target_id 를 비운다. userUid={}", userUid);
        return null;
      }
      return state.get().userId();
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      LOG.warn(
          "봇 감사 대상 번호 읽기 실패 — target_id 를 비운다. exception={}", exception.getClass().getSimpleName());
      return null;
    }
  }
}
