package com.yris.cowatch.tierlist.repository;

/**
 * 티어표 키 규약 — 도메인 칸 {@code cowatch:tier:*}.
 *
 * <p>실시간 상태·{@code dirty}·{@code active}에는 TTL이 없다(공유 노드의 축출은 TTL 키만 지운다 — 진짜 상태가 사라지면 안 된다). 버려도
 * 되는 값(레이트리밋 버킷·정리 잠금·보는 사람·채팅 메시지)에만 TTL을 건다.
 */
public final class TierRedisKeys {

  static final String PREFIX = "cowatch:tier:";

  /** RDS에 아직 반영하지 않은 티어표 ID. */
  public static final String DIRTY = PREFIX + "dirty";

  /** 티어표 ID → 마지막 이동(또는 올린) epoch ms — 정리 대상을 찾는다. */
  public static final String ACTIVE = PREFIX + "active";

  /** 정리 잠금. */
  public static final String SWEEP_LOCK = PREFIX + "lock:sweep";

  private TierRedisKeys() {}

  /** 티어표 실시간 상태 hash — {@code seq}·{@code epoch}·{@code at}·{@code locked}·{@code i:{itemId}}. */
  public static String state(String boardId) {
    return PREFIX + "board:" + boardId + ":state";
  }

  /** 보는 사람 zset. */
  public static String viewers(String boardId) {
    return PREFIX + "board:" + boardId + ":viewers";
  }

  /** 채팅 메시지 — 신고 때 원문을 맞춰 보려고 잠깐 둔다. */
  public static String chatMessage(String messageId) {
    return PREFIX + "chat:" + messageId;
  }

  /**
   * 레이트리밋 버킷.
   *
   * @param action 동작({@code move}·{@code create}·{@code comment}·{@code like}·{@code delete}·{@code
   *     report}·{@code chat})
   * @param scope {@code v}(방문자 번호)·{@code ip}·{@code m}(회원)
   * @param value 그 값
   */
  public static String rate(String action, String scope, String value) {
    return PREFIX + "rl:" + action + ":" + scope + ":" + value;
  }
}
