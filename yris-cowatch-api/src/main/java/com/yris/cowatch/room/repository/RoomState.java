package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Redis 방 상태 hash — 열린 방의 현재값 정본.
 *
 * <p>생성 시각은 epoch ms 정수로 둔다. 로비 생성 점수를 스크립트 안에서 계산하기 때문이다(응답에서는 서비스가 ISO-8601로 바꾼다).
 *
 * @param roomId {@code r_} + 32자
 * @param status 방 상태 — 열린 방만 Redis에 있다
 * @param visibility 방 종류
 * @param title 방제
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param hostId 지금 방장
 * @param hostVersion 지금 방장 버전
 * @param createdAtMs 생성 시각(epoch ms)
 * @param lobbySeq 방 일련번호 — 로비 점수의 동률을 깬다. 쓰기 전 값은 0
 * @param provider 방 OTT(SPEC-FDH-409-cowatch-api §3.7) — 만든 뒤 바뀌지 않는다. 이 칸이 없는 옛 hash(롤링 중 옛 태스크가
 *     만든 방)는 {@code NETFLIX}로 읽는다
 */
public record RoomState(
    String roomId,
    RoomStatus status,
    RoomVisibility visibility,
    String title,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    UUID hostId,
    long hostVersion,
    long createdAtMs,
    long lobbySeq,
    OttProvider provider) {

  public RoomState {
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** OTT 칸을 모르는 옛 값 — {@code NETFLIX}. */
  public RoomState(
      String roomId,
      RoomStatus status,
      RoomVisibility visibility,
      String title,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      UUID hostId,
      long hostVersion,
      long createdAtMs,
      long lobbySeq) {
    this(
        roomId,
        status,
        visibility,
        title,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        hostId,
        hostVersion,
        createdAtMs,
        lobbySeq,
        OttProvider.NETFLIX);
  }

  /** 스냅샷·판정이 읽는 필드 — 입장 코드 해시는 넣지 않는다(필드 이름으로만 읽어 해시가 방 상태 밖으로 나가지 않게). */
  static final List<String> FIELDS =
      List.of(
          "status",
          "visibility",
          "title",
          "cowatchTitleId",
          "startCowatchEpisodeId",
          "endCowatchEpisodeId",
          "hostId",
          "hostVersion",
          "createdAt",
          "lobbySeq",
          "provider");

  static RoomState fromHash(String roomId, Map<Object, Object> hash) {
    return new RoomState(
        roomId,
        RoomStatus.valueOf(text(hash, "status")),
        RoomVisibility.valueOf(text(hash, "visibility")),
        text(hash, "title"),
        Long.parseLong(text(hash, "cowatchTitleId")),
        Long.parseLong(text(hash, "startCowatchEpisodeId")),
        Long.parseLong(text(hash, "endCowatchEpisodeId")),
        UUID.fromString(text(hash, "hostId")),
        Long.parseLong(text(hash, "hostVersion")),
        Long.parseLong(text(hash, "createdAt")),
        Long.parseLong(text(hash, "lobbySeq")),
        OttProvider.orNetflix(optionalText(hash, "provider")));
  }

  /** 옛 hash에 없을 수 있는 칸 — 없으면 null. */
  private static String optionalText(Map<Object, Object> hash, String field) {
    Object value = hash.get(field);
    return value == null ? null : value.toString();
  }

  private static String text(Map<Object, Object> hash, String field) {
    Object value = hash.get(field);
    if (value == null) {
      throw new IllegalStateException("방 상태 hash에 %s가 없습니다".formatted(field));
    }
    return value.toString();
  }
}
