package com.yris.cowatch.room.dto.interdomain.command;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.usage.UsageContext;
import java.util.UUID;

/**
 * 방 생성 입력 — 형식 검증을 지난 요청 값.
 *
 * @param userId 생성자
 * @param title 방제(앞뒤 공백을 걷기 전)
 * @param visibility 방 종류
 * @param cowatchTitleId 같이보기 작품
 * @param startCowatchEpisodeId 시작 회차
 * @param endCowatchEpisodeId 끝 회차
 * @param joinCode 입장 코드. 공개방은 null이어야 한다
 * @param usage 요청의 이용 사건 기록 문맥 — 생성 성공 사건에만 쓴다
 * @param scheduleSlotId 이을 편성 ID — 시스템 계정만. null이면 편성과 잇지 않는다
 * @param provider 방 OTT. null이면 {@code NETFLIX}
 */
public record CreateRoomCommand(
    UUID userId,
    String title,
    RoomVisibility visibility,
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    String joinCode,
    UsageContext usage,
    String scheduleSlotId,
    OttProvider provider) {

  public CreateRoomCommand {
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** OTT 칸 없이 — {@code NETFLIX} 방. */
  public CreateRoomCommand(
      UUID userId,
      String title,
      RoomVisibility visibility,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      String joinCode,
      UsageContext usage,
      String scheduleSlotId) {
    this(
        userId,
        title,
        visibility,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        joinCode,
        usage,
        scheduleSlotId,
        OttProvider.NETFLIX);
  }

  /** 편성 ID 없이 — 편성과 잇지 않는 생성. */
  public CreateRoomCommand(
      UUID userId,
      String title,
      RoomVisibility visibility,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      String joinCode,
      UsageContext usage) {
    this(
        userId,
        title,
        visibility,
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        joinCode,
        usage,
        null,
        OttProvider.NETFLIX);
  }

  /** 입장 코드를 가리고 기록 문맥은 싣지 않는다 — 명령이 로그·예외 메시지에 실려도 코드·방문자 번호가 나가지 않게. */
  @Override
  public String toString() {
    return ("CreateRoomCommand[userId=%s, title=%s, visibility=%s, cowatchTitleId=%s,"
            + " startCowatchEpisodeId=%s, endCowatchEpisodeId=%s, joinCode=%s, scheduleSlotId=%s,"
            + " provider=%s]")
        .formatted(
            userId,
            title,
            visibility,
            cowatchTitleId,
            startCowatchEpisodeId,
            endCowatchEpisodeId,
            joinCode == null ? null : "***",
            scheduleSlotId,
            provider);
  }
}
