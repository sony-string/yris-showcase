package com.yris.cowatch.chat.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 채팅 방 설정 — 방마다 최대 한 행. 행은 방장이 처음 바꿀 때 생기고, 없으면 입장 알림 켬이다.
 *
 * <p>{@code roomId}는 방 ID의 논리 참조다(외래키 없음).
 */
@Entity
@Table(name = "chat_room_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatRoomSetting {

  @Id private String roomId;

  /** 입장 알림 켬. */
  private boolean joinNoticeEnabled;

  /** 마지막 변경 시각. */
  private Instant updatedAt;

  /**
   * 처음 바꿀 때 만드는 행.
   *
   * @param roomId 방
   * @param joinNoticeEnabled 입장 알림 켬
   * @param at 변경 시각
   */
  public ChatRoomSetting(String roomId, boolean joinNoticeEnabled, Instant at) {
    this.roomId = roomId;
    this.joinNoticeEnabled = joinNoticeEnabled;
    this.updatedAt = at;
  }

  /**
   * 입장 알림 켬을 바꾸고 변경 시각을 남긴다.
   *
   * @param enabled 입장 알림 켬
   * @param at 변경 시각
   */
  public void changeJoinNotice(boolean enabled, Instant at) {
    this.joinNoticeEnabled = enabled;
    this.updatedAt = at;
  }
}
