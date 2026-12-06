package com.yris.admin.cowatchbot.service;

import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotDetailResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotEventsResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotServerResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotSummaryResult;
import com.yris.admin.member.dto.interdomain.result.MemberProfileResult;
import com.yris.admin.member.service.MemberReader;
import jakarta.persistence.PersistenceException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;

/**
 * 감독 응답 조립(SPEC-FDH-307-admin-be §3.7) — 봇 한 개·기록 한 건의 모양 검사와, 계정 닉네임·작품·회차 이름 붙이기.
 *
 * <p>모양 검사는 계약의 일부만 본다: 봇은 {@code botId}·{@code userUid} UUID 표기, {@code settings} 형식 열, {@code
 * configVersion} 1 이상, {@code run}의 상태 3종·종료 사유 6종·연결 2종·{@code OFF}면 사유 있음. 기록은 {@code seq}·{@code
 * type} 9종·{@code occurredAt}·{@code detail} 객체. 그 밖의 칸은 해석하지 않고 그대로 넘긴다. 어긋나면 ERROR 로그에 {@code
 * botId}와 칸 이름만 쓴다.
 *
 * <p>이름 읽기는 일괄이다 — 회원은 uid 묶음으로 1회, 작품은 작품마다 1회. 읽기 경계는 {@link MemberReader}·{@link
 * CowatchBotCatalogReader}가 스스로 선언한다(이 클래스에는 트랜잭션이 없다).
 */
@Component
public class CowatchBotResponseAssembler {

  static final Set<String> STATUSES = Set.of("OFF", "OPENING", "RUNNING");
  static final Set<String> ACTIVE_STATUSES = Set.of("OPENING", "RUNNING");
  static final Set<String> END_REASONS =
      Set.of(
          "ADMIN",
          "FINAL_EPISODE_ENDED",
          "LOGIN_REJECTED",
          "LOGIN_EXPIRED",
          "RECONSENT_REQUIRED",
          "CRASHED");
  static final Set<String> CONNECTIONS = Set.of("CONNECTED", "RECONNECTING");
  static final Set<String> RECORD_TYPES =
      Set.of(
          "ROOM_OPENED",
          "NEXT_EPISODE",
          "DISCONNECTED",
          "RECONNECTED",
          "LOGIN_REFRESHED",
          "LOGIN_REJECTED",
          "FINAL_EPISODE_ENDED",
          "WAIT_NOTICE_SENT",
          "BOT_ENDED");

  private static final Logger LOG = LoggerFactory.getLogger(CowatchBotResponseAssembler.class);
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private final MemberReader memberReader;
  private final CowatchBotCatalogReader catalogReader;

  public CowatchBotResponseAssembler(
      MemberReader memberReader, CowatchBotCatalogReader catalogReader) {
    this.memberReader = memberReader;
    this.catalogReader = catalogReader;
  }

  // ─────────────────────────── 모양 검사 ───────────────────────────

  /** 봇 한 개. 어긋나면 ERROR 로그를 남기고 비어 있다. */
  Optional<SupervisedBot> bot(JsonNode node) {
    try {
      return Optional.of(parseBot(node));
    } catch (CowatchBotRequestValidator.FormatViolation violation) {
      LOG.error("봇 서버 응답의 봇 모양이 다름 — botId={} field={}", readableBotId(node), violation.field());
      return Optional.empty();
    }
  }

  /** 기록 한 건. 어긋나면 ERROR 로그를 남기고 비어 있다({@code detail} null 도 어긋남이다). */
  Optional<CowatchBotEventsResult.Event> event(UUID botId, JsonNode node) {
    try {
      return Optional.of(parseEvent(node));
    } catch (CowatchBotRequestValidator.FormatViolation violation) {
      LOG.error("봇 서버 응답의 기록 모양이 다름 — 그 기록을 뺀다. botId={} field={}", botId, violation.field());
      return Optional.empty();
    }
  }

  private static SupervisedBot parseBot(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new CowatchBotRequestValidator.FormatViolation("bot");
    }
    UUID botId = uuid(node.get("botId"), "botId");
    UUID userUid = uuid(node.get("userUid"), "userUid");
    BotSettings settings = CowatchBotRequestValidator.storedSettings(node.get("settings"));
    JsonNode configVersion = node.get("configVersion");
    if (configVersion == null
        || !configVersion.isIntegralNumber()
        || !configVersion.canConvertToLong()
        || configVersion.asLong() < 1) {
      throw new CowatchBotRequestValidator.FormatViolation("configVersion");
    }
    JsonNode run = node.get("run");
    if (run == null || !run.isObject()) {
      throw new CowatchBotRequestValidator.FormatViolation("run");
    }
    String status = oneOf(run.get("status"), STATUSES, false, "run.status");
    String endReason = oneOf(run.get("endReason"), END_REASONS, true, "run.endReason");
    String connection = oneOf(run.get("connection"), CONNECTIONS, true, "run.connection");
    if ("OFF".equals(status) && endReason == null) {
      throw new CowatchBotRequestValidator.FormatViolation("run.endReason");
    }
    return new SupervisedBot(
        botId,
        userUid,
        settings,
        node.get("settings"),
        configVersion.asLong(),
        value(node, "createdAt"),
        value(node, "createdBy"),
        value(node, "updatedAt"),
        value(node, "updatedBy"),
        new SupervisedRun(status, endReason, connection, run));
  }

  private static CowatchBotEventsResult.Event parseEvent(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new CowatchBotRequestValidator.FormatViolation("record");
    }
    JsonNode seq = node.get("seq");
    if (seq == null || !seq.isIntegralNumber() || !seq.canConvertToLong() || seq.asLong() < 1) {
      throw new CowatchBotRequestValidator.FormatViolation("seq");
    }
    String type = oneOf(node.get("type"), RECORD_TYPES, false, "type");
    JsonNode occurredAt = node.get("occurredAt");
    if (occurredAt == null || !occurredAt.isString() || !isInstant(occurredAt.asString())) {
      throw new CowatchBotRequestValidator.FormatViolation("occurredAt");
    }
    JsonNode detail = node.get("detail");
    if (detail == null || !detail.isObject()) {
      throw new CowatchBotRequestValidator.FormatViolation("detail");
    }
    return new CowatchBotEventsResult.Event(seq.asLong(), type, occurredAt.asString(), detail);
  }

  private static UUID uuid(JsonNode node, String field) {
    if (node == null || !node.isString()) {
      throw new CowatchBotRequestValidator.FormatViolation(field);
    }
    return CowatchBotRequestValidator.uuidText(node.asString())
        .orElseThrow(() -> new CowatchBotRequestValidator.FormatViolation(field));
  }

  /** 정해 둔 값 중 하나. {@code nullable}이면 없음·null 은 null. */
  private static String oneOf(JsonNode node, Set<String> allowed, boolean nullable, String field) {
    if (node == null || node.isNull()) {
      if (nullable) {
        return null;
      }
      throw new CowatchBotRequestValidator.FormatViolation(field);
    }
    if (!node.isString() || !allowed.contains(node.asString())) {
      throw new CowatchBotRequestValidator.FormatViolation(field);
    }
    return node.asString();
  }

  private static boolean isInstant(String text) {
    try {
      Instant.parse(text);
      return true;
    } catch (DateTimeParseException exception) {
      return false;
    }
  }

  /**
   * 감독 봇의 {@code userUid}만 읽는다 — 다른 칸 모양은 보지 않는다(같은 계정 검사·계정 지우기 판정, SPEC-FDH-307-admin-be §3.6 ·
   * SPEC-FDH-336-admin-be §3.4). 없거나 UUID 표기가 아니면 비어 있다.
   */
  static Optional<UUID> userUidOf(JsonNode bot) {
    JsonNode uid = bot == null ? null : bot.get("userUid");
    if (uid == null || !uid.isString()) {
      return Optional.empty();
    }
    return CowatchBotRequestValidator.uuidText(uid.asString());
  }

  /** 로그용 botId — 읽을 수 없으면 값 대신 표시만. */
  static String readableBotId(JsonNode node) {
    JsonNode botId = node == null ? null : node.get("botId");
    if (botId == null || !botId.isString()) {
      return "<unreadable>";
    }
    return CowatchBotRequestValidator.uuidText(botId.asString())
        .map(UUID::toString)
        .orElse("<unreadable>");
  }

  // ─────────────────────────── 이름 재료 ───────────────────────────

  /** 조회용 — 읽기 실패는 그대로 던진다(컨트롤러 advice 가 503 {@code upstream-unavailable}). */
  Names namesForQuery(Collection<SupervisedBot> bots) {
    return new Names(profiles(bots), titles(bots));
  }

  /** 명령 응답용 — 읽기 실패면 그 칸을 비우고 ERROR 로그(ARCH §5 ① 오류 표). DB 밖 예외는 그대로 던진다. */
  Names namesForCommand(Collection<SupervisedBot> bots) {
    Map<UUID, MemberProfileResult> profiles;
    try {
      profiles = profiles(bots);
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      LOG.error(
          "봇 명령 뒤 계정 이름 읽기 실패 — 이름 칸을 비운다. exception={}", exception.getClass().getSimpleName());
      profiles = Map.of();
    }
    Map<Long, CatalogTitle> titles;
    try {
      titles = titles(bots);
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      LOG.error(
          "봇 명령 뒤 작품 이름 읽기 실패 — 이름 칸을 비운다. exception={}", exception.getClass().getSimpleName());
      titles = Map.of();
    }
    return new Names(profiles, titles);
  }

  private Map<UUID, MemberProfileResult> profiles(Collection<SupervisedBot> bots) {
    List<UUID> uids = bots.stream().map(SupervisedBot::userUid).distinct().toList();
    Map<UUID, MemberProfileResult> profiles = new LinkedHashMap<>();
    if (uids.isEmpty()) {
      return profiles;
    }
    memberReader.findProfiles(uids).forEach(profile -> profiles.put(profile.uid(), profile));
    return profiles;
  }

  private Map<Long, CatalogTitle> titles(Collection<SupervisedBot> bots) {
    List<Long> ids = bots.stream().map(bot -> bot.settings().cowatchTitleId()).distinct().toList();
    if (ids.isEmpty()) {
      return Map.of();
    }
    return catalogReader.loadAll(ids);
  }

  // ─────────────────────────── 응답 조립 ───────────────────────────

  CowatchBotSummaryResult summary(SupervisedBot bot, Names names) {
    BotSettings settings = bot.settings();
    MemberProfileResult profile = names.profiles().get(bot.userUid());
    CatalogTitle catalog = names.titles().get(settings.cowatchTitleId());
    return new CowatchBotSummaryResult(
        bot.botId(),
        new CowatchBotSummaryResult.Account(
            bot.userUid(),
            profile == null ? null : profile.nickname(),
            profile == null ? null : profile.nicknameCode()),
        new CowatchBotSummaryResult.Title(
            settings.cowatchTitleId(), catalog == null ? null : catalog.titleKo()),
        new CowatchBotSummaryResult.Range(
            rangeEpisode(settings.startCowatchEpisodeId(), catalog),
            rangeEpisode(settings.endCowatchEpisodeId(), catalog)),
        catalog == null
            ? 0
            : catalog.playableCount(
                settings.startCowatchEpisodeId(),
                settings.endCowatchEpisodeId(),
                settings.provider()),
        settings.roomTitle(),
        run(bot.run(), catalog));
  }

  CowatchBotDetailResult detail(CowatchBotServerResult server, SupervisedBot bot, Names names) {
    BotSettings settings = bot.settings();
    BotSettings.WaitNotice notice = settings.waitNotice();
    return new CowatchBotDetailResult(
        server,
        summary(bot, names),
        new CowatchBotDetailResult.Settings(
            settings.cowatchTitleId(),
            settings.startCowatchEpisodeId(),
            settings.endCowatchEpisodeId(),
            settings.roomTitle(),
            settings.reopenAfterFinal(),
            settings.endTrimSec(),
            new CowatchBotDetailResult.WaitNotice(
                notice.leadSec(), notice.nextEpisodeText(), notice.finalEpisodeText()),
            settings.provider().name()),
        bot.configVersion(),
        bot.createdAt(),
        bot.createdBy(),
        bot.updatedAt(),
        bot.updatedBy());
  }

  private static CowatchBotSummaryResult.Episode rangeEpisode(
      long cowatchEpisodeId, CatalogTitle catalog) {
    Optional<CatalogTitle.CatalogEpisode> episode =
        catalog == null ? Optional.empty() : catalog.episode(cowatchEpisodeId);
    return new CowatchBotSummaryResult.Episode(
        NODES.numberNode(cowatchEpisodeId),
        episode.<JsonNode>map(e -> NODES.numberNode(e.seasonNumber())).orElse(NullNode.instance),
        episode.<JsonNode>map(e -> NODES.numberNode(e.episodeNumber())).orElse(NullNode.instance),
        episode.map(CatalogTitle.CatalogEpisode::titleKo).orElse(null));
  }

  private static CowatchBotSummaryResult.Run run(SupervisedRun run, CatalogTitle catalog) {
    JsonNode raw = run.raw();
    return new CowatchBotSummaryResult.Run(
        run.status(),
        run.endReason(),
        value(raw, "startedAt"),
        value(raw, "endedAt"),
        value(raw, "lastReportAt"),
        value(raw, "configVersion"),
        value(raw, "pendingConfigVersion"),
        progress(run, catalog));
  }

  /** {@code RUNNING}이고 {@code room}·{@code episode}가 객체일 때만. */
  private static CowatchBotSummaryResult.Progress progress(
      SupervisedRun run, CatalogTitle catalog) {
    JsonNode raw = run.raw();
    JsonNode room = raw.get("room");
    JsonNode episode = raw.get("episode");
    if (!"RUNNING".equals(run.status())
        || room == null
        || !room.isObject()
        || episode == null
        || !episode.isObject()) {
      return null;
    }
    JsonNode next = raw.get("nextEpisode");
    return new CowatchBotSummaryResult.Progress(
        value(room, "roomId"),
        value(room, "roomTitle"),
        value(room, "roomOpenedAt"),
        progressEpisode(episode, catalog),
        next != null && next.isObject() ? progressEpisode(next, catalog) : null,
        value(raw, "positionMs"),
        value(raw, "episodeLengthMs"),
        value(raw, "viewerCount"),
        value(raw, "roundIndex"),
        value(raw, "roundTotal"),
        run.connection());
  }

  /** 감독 회차 조각 그대로 + 작품 DB 의 회차 이름. */
  private static CowatchBotSummaryResult.Episode progressEpisode(
      JsonNode node, CatalogTitle catalog) {
    JsonNode id = node.get("cowatchEpisodeId");
    String titleKo = null;
    if (catalog != null && id != null && id.isIntegralNumber() && id.canConvertToLong()) {
      titleKo = catalog.episode(id.asLong()).map(CatalogTitle.CatalogEpisode::titleKo).orElse(null);
    }
    return new CowatchBotSummaryResult.Episode(
        value(node, "cowatchEpisodeId"),
        value(node, "seasonNumber"),
        value(node, "episodeNumber"),
        titleKo);
  }

  /** 칸 값 그대로 — 없으면 JSON null. */
  private static JsonNode value(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    return value == null || value.isMissingNode() ? NullNode.instance : value;
  }

  // ─────────────────────────── 재료 record ───────────────────────────

  /**
   * 모양 검사를 지난 감독 봇.
   *
   * @param settingsRaw 감독 {@code settings} 원문 — 감사 {@code detail.settings}에 그대로 쓴다
   */
  record SupervisedBot(
      UUID botId,
      UUID userUid,
      BotSettings settings,
      JsonNode settingsRaw,
      long configVersion,
      JsonNode createdAt,
      JsonNode createdBy,
      JsonNode updatedAt,
      JsonNode updatedBy,
      SupervisedRun run) {}

  /**
   * 감독 {@code BotRun} — 검사한 세 칸과 원문.
   *
   * @param raw {@code BotRun} 원문 객체
   */
  record SupervisedRun(String status, String endReason, String connection, JsonNode raw) {

    /** {@code OPENING}·{@code RUNNING}. */
    boolean active() {
      return ACTIVE_STATUSES.contains(status);
    }
  }

  /** 이름 재료 — 빠진 키는 「없음」으로 그린다. */
  record Names(Map<UUID, MemberProfileResult> profiles, Map<Long, CatalogTitle> titles) {}
}
