package com.yris.cowatch.sync.controller.external;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.sync.dto.interdomain.command.SyncOperationCommand;
import com.yris.cowatch.sync.service.SyncCommandService;
import java.security.Principal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;
import tools.jackson.databind.JsonNode;

/**
 * 방장 보고 {@code SEND /app/rooms/{roomId}/sync}(SPEC §3.1).
 *
 * <p>방 ID 모양과 「이 연결이 그 방을 구독 중」인지는 방 담당 인터셉터가 핸들러 앞에서 본다 — 여기 온 보고자는 그 방을 구독한 참여자다. 방장이 아닌 보고는 방
 * 도메인의 방장 확인({@code RoomAccess.isHost})으로 먼저 거르고, 받아들일지는 {@code sync-op} 안 방장 확인이 정한다.
 *
 * <p>본문을 {@code JsonNode}로 받아 직접 검사한다 — 타입 있는 칸으로 받으면 숫자 문자열을 숫자로 바꿔 통과시킬 수 있다. 헤더 {@code
 * x-request-id}는 보지 않는다. 형식 위반을 포함해 어떤 결과도 오류 큐로 보내지 않는다(LD-5) — 로그·지표만 남긴다.
 */
@Slf4j(topic = "com.yris.cowatch.sync")
@Controller
public class SyncStompController {

  static final String TYPE = "report";
  static final long MAX_POSITION_MS = 86_400_000L;

  /** 순번·방장 버전 상한 2^53 − 1 — 스크립트(Lua)는 수를 double로 다뤄 그보다 크면 비교가 어긋난다. */
  static final long MAX_SAFE_INTEGER = (1L << 53) - 1;

  static final Set<String> STATUSES = Set.of("PLAYING", "PAUSED", "BUFFERING", "AD", "ENDED");
  static final Set<String> CAUSES =
      Set.of("tick", "play", "pause", "seek", "buffer", "ad", "episode", "newhost");

  static final String SEEK = "seek";
  static final Set<String> SKIPS = Set.of("intro", "recap");

  private final SyncCommandService commands;

  public SyncStompController(SyncCommandService commands) {
    this.commands = commands;
  }

  /**
   * 보고 하나를 받는다. 받아들이면 방 전원에게 {@code sync.state}가 나가고 이 세션에 따로 답하지 않는다.
   *
   * @param roomId 목적지의 방
   * @param user 연결의 사용자 — 보고자는 이 값으로만 정한다
   * @param body 본문 JSON — 없거나 객체가 아니면 형식 위반
   */
  @MessageMapping("/rooms/{roomId}/sync")
  public void report(
      @DestinationVariable String roomId,
      Principal user,
      @Payload(required = false) JsonNode body) {
    UUID userId = UUID.fromString(user.getName());
    Optional<SyncOperationCommand> command = parse(roomId, userId, body);
    if (command.isEmpty()) {
      commands.invalid(roomId, userId);
      return;
    }
    commands.report(command.get());
  }

  /**
   * 핸들러 밖에서 난 예외 — 오류 큐로 보내지 않고 여기서 멈춘다(STOMP ERROR 프레임·연결 종료로 번지지 않게).
   *
   * <p>JSON이 아닌 본문은 인자 변환 단계의 {@link MessageConversionException}으로 온다 — 핸들러를 거치지 않으니 다른 형식 위반과 같이
   * 여기서 세고 남긴다. 그 밖의 예상 못 한 예외는 ERROR로 남긴다.
   */
  @MessageExceptionHandler
  public void failed(Exception e, @DestinationVariable String roomId, Principal user) {
    if (e instanceof MessageConversionException) {
      commands.invalid(roomId, user == null ? null : UUID.fromString(user.getName()));
      return;
    }
    log.atError()
        .setMessage("sync.error")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", "stomp")
        .addKeyValue("error", e.getClass().getName())
        .log();
  }

  /**
   * 형식 검사(SPEC §3.1) — 남는 칸은 무시한다. 선택 칸 {@code skip}은 {@code seek} 보고의 {@code intro}·{@code recap}만
   * 받고, 그 밖이면 보고는 그대로 두고 {@code skip}만 버린다(SPEC-FDH-376 §2).
   *
   * @return 위반이면 빈 값
   */
  static Optional<SyncOperationCommand> parse(String roomId, UUID userId, JsonNode body) {
    if (body == null || !body.isObject()) {
      return Optional.empty();
    }
    String type = string(body.get("type"));
    Long seq = integer(body.get("seq"), 1, MAX_SAFE_INTEGER);
    Long hostVersion = integer(body.get("hostVersion"), 0, MAX_SAFE_INTEGER);
    Long cowatchEpisodeId = integer(body.get("cowatchEpisodeId"), 1, Long.MAX_VALUE);
    Optional<ReportedVideo> video = video(body);
    Long positionMs = integer(body.get("positionMs"), 0, MAX_POSITION_MS);
    String status = string(body.get("status"));
    String cause = string(body.get("cause"));
    if (!TYPE.equals(type)
        || seq == null
        || hostVersion == null
        || cowatchEpisodeId == null
        || video.isEmpty()
        || positionMs == null
        || status == null
        || !STATUSES.contains(status)
        || cause == null
        || !CAUSES.contains(cause)) {
      return Optional.empty();
    }
    return Optional.of(
        new SyncOperationCommand(
            roomId,
            userId,
            seq,
            hostVersion,
            cowatchEpisodeId,
            video.get().provider(),
            video.get().videoId(),
            positionMs,
            status,
            cause,
            skip(cause, string(body.get("skip")))));
  }

  /** 보고한 OTT와 영상 코드. */
  private record ReportedVideo(OttProvider provider, String videoId) {}

  /**
   * OTT·영상 검사(SPEC-FDH-409-cowatch-api §3.6) — {@code provider}가 없거나 null이면 옛 모양이라 {@code
   * netflixVideoId}를 넷플릭스 형식으로 보고 NETFLIX 보고로 받는다. {@code provider}가 있으면 {@code videoId}를 그 OTT
   * 형식으로 보고 {@code netflixVideoId}는 읽지 않는다. 그 밖 글자·글자 아닌 값은 형식 위반이다.
   *
   * @return 위반이면 빈 값
   */
  private static Optional<ReportedVideo> video(JsonNode body) {
    JsonNode providerNode = body.get("provider");
    if (providerNode == null || providerNode.isNull()) {
      String legacy = string(body.get("netflixVideoId"));
      return OttProvider.NETFLIX.isVideoId(legacy)
          ? Optional.of(new ReportedVideo(OttProvider.NETFLIX, legacy))
          : Optional.empty();
    }
    Optional<OttProvider> provider = OttProvider.parse(string(providerNode));
    if (provider.isEmpty()) {
      return Optional.empty();
    }
    String videoId = string(body.get("videoId"));
    return provider.get().isVideoId(videoId)
        ? Optional.of(new ReportedVideo(provider.get(), videoId))
        : Optional.empty();
  }

  private static String skip(String cause, String skip) {
    return SEEK.equals(cause) && skip != null && SKIPS.contains(skip) ? skip : null;
  }

  /** JSON 정수, {@code long} 범위, 하한·상한 안 — 아니면 null. */
  private static Long integer(JsonNode node, long min, long max) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
      return null;
    }
    long value = node.longValue();
    return value < min || value > max ? null : value;
  }

  /** JSON 문자열 — 아니면 null. */
  private static String string(JsonNode node) {
    return node != null && node.isString() ? node.asString() : null;
  }
}
