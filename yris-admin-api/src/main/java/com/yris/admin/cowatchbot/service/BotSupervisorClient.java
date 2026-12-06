package com.yris.admin.cowatchbot.service;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 봇 서버 감독 REST 클라이언트(SPEC-FDH-307-admin-be §3.6 · ARCH-FDH-307 §5 ②) — {@code /health}를 뺀 7개 경로를 한
 * 번씩 부른다. 다시 시도하지 않는다. 통합 테스트는 이 경계를 목으로 갈아 끼운다.
 *
 * <p>최상위 칸({@code instanceId}·{@code startedAt}·{@code bots}·{@code bot}·{@code records})의 모양만 여기서
 * 본다. 봇 한 개·기록 한 건의 모양 검사는 {@link CowatchBotResponseAssembler} 몫이라 원문 JSON 으로 넘긴다.
 */
public interface BotSupervisorClient {

  /** {@code GET /bots} — {@code bots}는 추가한 순서. */
  Reply<BotsPage> listBots();

  /** {@code GET /bots/{botId}} — 모르는 봇은 {@link Outcome#NOT_FOUND}. */
  Reply<BotPage> getBot(UUID botId);

  /**
   * {@code POST /bots} — 만들고 바로 실행. 같은 계정 봇이 있으면 {@link Outcome#ACCOUNT_IN_USE}.
   *
   * @param refreshToken core 가 발급한 시스템 계정 첫 RT — 넘긴 뒤 부르는 쪽은 참조를 버린다
   */
  Reply<Accepted> createBot(UUID userUid, String refreshToken, BotSettings settings, String actor);

  /**
   * 편성 봇 {@code POST /bots} — {@link #createBot}과 같은 경로·갈래이고 {@code settings}에 {@code schedule}이 더
   * 실린다(편성 실행 예약 작업만 부른다).
   *
   * @param refreshToken core 가 발급한 시스템 계정 첫 RT — 넘긴 뒤 부르는 쪽은 참조를 버린다
   */
  Reply<Accepted> createScheduledBot(
      UUID userUid, String refreshToken, ScheduledBotSettings settings, String actor);

  /**
   * {@code POST /bots/{botId}/start} — 돌면 {@link Outcome#RUNNING}, 모르면 {@link Outcome#NOT_FOUND}.
   *
   * @param refreshToken core 가 발급한 시스템 계정 첫 RT — 넘긴 뒤 부르는 쪽은 참조를 버린다
   */
  Reply<Accepted> startBot(UUID botId, String refreshToken);

  /** {@code POST /bots/{botId}/stop} — 안 도는 봇도 202. */
  Reply<Accepted> stopBot(UUID botId);

  /** {@code PUT /bots/{botId}/settings} — {@code applyMode}는 바꾸지 않고 넘긴다(null 이면 null). */
  Reply<Accepted> updateSettings(
      UUID botId, BotSettings settings, ApplyMode applyMode, String actor);

  /** {@code DELETE /bots/{botId}} — 돌면 {@link Outcome#RUNNING}. 응답 {@code bot}은 지운 봇이다. */
  Reply<Accepted> deleteBot(UUID botId);

  /** 응답 갈래(SPEC §3.6 표). 로그는 클라이언트가 이미 남겼다. */
  enum Outcome {
    /** 2xx, 최상위 모양 통과. */
    OK,
    /** 404 {@code bot-not-found}({@code {botId}} 경로). */
    NOT_FOUND,
    /** 409 {@code bot-running}. */
    RUNNING,
    /** 409 {@code bot-account-in-use}. */
    ACCOUNT_IN_USE,
    /** 설정 빔·연결 실패·시간 초과·5xx·약속 밖 상태·깨진 JSON·최상위 모양 다름. */
    UNAVAILABLE
  }

  /**
   * 감독 응답 하나.
   *
   * @param body {@link Outcome#OK}일 때만 있다
   */
  record Reply<T>(Outcome outcome, T body) {

    public static <T> Reply<T> ok(T body) {
      return new Reply<>(Outcome.OK, body);
    }

    public static <T> Reply<T> of(Outcome outcome) {
      return new Reply<>(outcome, null);
    }
  }

  /**
   * {@code GET /bots} 200.
   *
   * @param startedAt 감독 부팅 시각 — ISO 문자열 그대로
   * @param bots 봇 원문, 감독이 준 순서
   */
  record BotsPage(String instanceId, String startedAt, List<JsonNode> bots) {

    public BotsPage {
      bots = List.copyOf(bots);
    }
  }

  /**
   * {@code GET /bots/{botId}} 200.
   *
   * @param records 기록 원문, 최신순 200건 이하
   */
  record BotPage(String instanceId, String startedAt, JsonNode bot, List<JsonNode> records) {

    public BotPage {
      records = List.copyOf(records);
    }
  }

  /**
   * 명령 202 — 응답에 {@code startedAt}이 없다.
   *
   * @param bot 명령 뒤 봇 원문(지우기는 지운 봇)
   */
  record Accepted(String instanceId, JsonNode bot) {}
}
