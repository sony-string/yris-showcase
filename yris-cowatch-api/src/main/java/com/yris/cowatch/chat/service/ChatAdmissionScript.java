package com.yris.cowatch.chat.service;

import com.yris.cowatch.common.config.ChatFloodProperties;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 수락 판정 — 재전송 확인과 도배 판정을 Redis 스크립트({@code redis/chat-admit.lua}) 한 번으로 한다.
 *
 * <p>스크립트 한 번이 원자 단위라, 한 사용자의 여러 기기가 여러 서버에서 동시에 보내도 제한 시간 안 수락 수가 한도를 넘지 않는다. 판정 시각은 서버마다 다른 앱 시계가
 * 아니라 Redis {@code TIME}이다. 재전송은 도배 판정 전에 돌려보내 세지 않는다.
 *
 * <p>키 셋을 한 스크립트에서 쓰므로 Redis가 클러스터 모드가 아니어야 한다.
 */
@Component
public class ChatAdmissionScript {

  /** 설정 갱신 스케줄러가 RDS 설정 행을 복사해 두는 해시 — 필드 {@code windowMs}·{@code maxCount}. */
  static final String CONFIG_KEY = "cowatch:chat:flood-config";

  /** 재전송 확인 키 수명. 클라이언트 자동 재전송 창(1분)에 여유를 더했다 — 이 창 밖의 재전송은 새 메시지가 된다. */
  static final Duration IDEMPOTENCY_TTL = Duration.ofMinutes(3);

  private final StatefulRedisConnection<String, String> chatRedis;
  private final ChatFloodProperties defaults;
  private final String script;

  /**
   * 스크립트를 읽어 둔다.
   *
   * @param chatRedis 채팅 전용 연결 — 명령 제한 시간 200ms
   * @param defaults Redis 설정 키가 없을 때 쓰는 앱 기본값
   */
  public ChatAdmissionScript(
      StatefulRedisConnection<String, String> chatRedis, ChatFloodProperties defaults) {
    this.chatRedis = chatRedis;
    this.defaults = defaults;
    try {
      this.script =
          new ClassPathResource("redis/chat-admit.lua").getContentAsString(StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 재전송 확인 키. 값은 처음 발급한 messageId다. */
  static String idempotencyKey(String roomId, UUID userId, String requestId) {
    return "cowatch:chat:room:" + roomId + ":req:" + userId + ":" + requestId;
  }

  /** 수락 기록 키 — 방·사용자별 sorted set(member messageId, score 수락 시각). */
  static String floodKey(String roomId, UUID userId) {
    return "cowatch:chat:room:" + roomId + ":flood:" + userId;
  }

  /**
   * 한 건을 판정한다.
   *
   * @param roomId 방
   * @param userId 보낸 사용자 — 기기와 관계없이 이 값으로 센다
   * @param requestId 검증을 통과한 {@code x-request-id}
   * @param messageId 새로 발급한 messageId — 수락될 때만 쓰인다
   * @return 판정 결과. Redis 오류·제한 시간 초과는 실패한 future로 온다
   */
  public CompletableFuture<ChatAdmission> admit(
      String roomId, UUID userId, String requestId, String messageId) {
    String[] keys = {
      idempotencyKey(roomId, userId, requestId), floodKey(roomId, userId), CONFIG_KEY
    };
    return chatRedis
        .async()
        .<List<Object>>eval(
            script,
            ScriptOutputType.MULTI,
            keys,
            messageId,
            Long.toString(IDEMPOTENCY_TTL.toMillis()),
            Long.toString(defaults.defaultWindowMs()),
            Integer.toString(defaults.defaultMaxCount()))
        .toCompletableFuture()
        .thenApply(ChatAdmissionScript::toAdmission);
  }

  /**
   * 수락을 되돌린다 — 재전송 확인 키와 수락 기록의 그 원소를 지운다. 수락 뒤 messageId가 다른 메시지와 겹쳐 저장하지 못했을 때 쓴다. 되돌리지 않으면 재전송이
   * 새 messageId로 다시 수락되어 한 메시지를 두 번 센다.
   *
   * @param roomId 방
   * @param userId 보낸 사용자
   * @param requestId 되돌릴 요청의 {@code x-request-id}
   * @param messageId 되돌릴 수락의 messageId
   * @return 두 삭제가 끝나면 완료된다. 실패해도 예외로 끝나지 않는다 — 되돌리기는 최선 노력이다
   */
  public CompletableFuture<Void> release(
      String roomId, UUID userId, String requestId, String messageId) {
    RedisAsyncCommands<String, String> redis = chatRedis.async();
    return CompletableFuture.allOf(
            redis.del(idempotencyKey(roomId, userId, requestId)).toCompletableFuture(),
            redis.zrem(floodKey(roomId, userId), messageId).toCompletableFuture())
        .handle((done, failure) -> null);
  }

  private static ChatAdmission toAdmission(List<Object> reply) {
    String messageId = (String) reply.get(1);
    return switch ((String) reply.get(0)) {
      case "A" -> new ChatAdmission.Accepted(messageId);
      case "D" -> new ChatAdmission.Duplicate(messageId);
      case "R" -> new ChatAdmission.RateLimited();
      default -> throw new IllegalStateException("unexpected chat-admit reply " + reply);
    };
  }
}
