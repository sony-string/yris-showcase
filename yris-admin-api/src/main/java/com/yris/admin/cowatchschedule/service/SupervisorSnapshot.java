package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 감독 {@code GET /bots} 한 번 — 편성 실행이 보는 칸만 읽은 모습.
 *
 * <p>봇마다 {@code botId}·{@code userUid}·{@code run.status}·{@code run.endReason}·{@code
 * settings.schedule.slotId}만 읽는다. 다른 칸 모양은 보지 않는다 — 어드민 목록 응답의 모양 검사({@code
 * CowatchBotResponseAssembler})와 달리 여기는 봇을 그리지 않는다.
 *
 * @param instanceId 감독 부팅 ID — 다시 뜨면 바뀐다
 * @param bots 번호를 읽은 봇
 * @param boundAccounts 봇에 묶인 계정 전부(상태 무관 — 감독은 꺼진 봇의 계정도 다른 봇에 주지 않는다)
 * @param complete 모든 봇의 번호와 계정을 읽었나 — 아니면 그 봇이 편성 봇인지·어느 계정을 쥐었는지 모른다
 */
public record SupervisorSnapshot(
    String instanceId, Map<UUID, Bot> bots, Set<UUID> boundAccounts, boolean complete) {

  private static final Pattern UUID_TEXT =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  public SupervisorSnapshot {
    bots = Map.copyOf(bots);
    boundAccounts = Set.copyOf(boundAccounts);
  }

  /** 감독 목록에서 읽는다. */
  public static SupervisorSnapshot of(BotsPage page) {
    Map<UUID, Bot> bots = new LinkedHashMap<>();
    Set<UUID> bound = new HashSet<>();
    boolean complete = true;
    for (JsonNode node : page.bots()) {
      Optional<UUID> botId = uuid(node == null ? null : node.get("botId"));
      Optional<UUID> userUid = uuid(node == null ? null : node.get("userUid"));
      userUid.ifPresent(bound::add);
      if (botId.isEmpty() || userUid.isEmpty()) {
        complete = false;
        continue;
      }
      JsonNode run = node.get("run");
      bots.put(
          botId.get(),
          new Bot(
              botId.get(),
              userUid.get(),
              text(run, "status"),
              text(run, "endReason"),
              uuid(node.path("settings").path("schedule").get("slotId")).orElse(null)));
    }
    return new SupervisorSnapshot(page.instanceId(), bots, bound, complete);
  }

  /** 감독 명령 응답 {@code bot}의 번호 — 못 읽으면 비어 있다. */
  public static Optional<UUID> botIdOf(JsonNode bot) {
    return uuid(bot == null ? null : bot.get("botId"));
  }

  public Optional<Bot> bot(UUID botId) {
    return Optional.ofNullable(bots.get(botId));
  }

  /** 그 계정을 쥔 봇. */
  public Optional<Bot> botOfAccount(UUID accountUid) {
    return bots.values().stream().filter(bot -> bot.userUid().equals(accountUid)).findFirst();
  }

  private static Optional<UUID> uuid(JsonNode node) {
    if (node == null || !node.isString() || !UUID_TEXT.matcher(node.asString()).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(node.asString().toLowerCase(Locale.ROOT)));
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    return value != null && value.isString() ? value.asString() : null;
  }

  /**
   * 감독 봇 하나.
   *
   * @param status {@code OFF}·{@code OPENING}·{@code RUNNING} — 못 읽으면 null
   * @param endReason 꺼진 사유 — 없으면 null
   * @param scheduleSlotId 편성 봇이면 그 편성 — 감독이 돌려주지 않았거나 편성 봇이 아니면 null
   */
  public record Bot(
      UUID botId, UUID userUid, String status, String endReason, UUID scheduleSlotId) {

    static final List<String> ACTIVE = List.of("OPENING", "RUNNING");

    public boolean active() {
      return ACTIVE.contains(status);
    }

    public boolean off() {
      return "OFF".equals(status);
    }
  }
}
