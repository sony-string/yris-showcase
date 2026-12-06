package com.yris.cowatch.chat.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 채팅 사용자 설정 — 계정마다 최대 한 행. 행은 처음 바꿀 때 생기고, 없으면 클린챗 켜짐이다.
 *
 * <p>{@code userId}는 core {@code users.uid}의 논리 참조다(외래키 없음 — cowatch에는 사용자 테이블이 없다).
 */
@Entity
@Table(name = "chat_user_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatUserSetting {

  @Id private UUID userId;

  /** 클린챗 켜짐. */
  private boolean cleanbotEnabled;

  /** 마지막 변경 시각. */
  private Instant updatedAt;

  /**
   * 처음 바꿀 때 만드는 행.
   *
   * @param userId 계정 UID
   * @param cleanbotEnabled 클린챗 켜짐
   * @param at 변경 시각
   */
  public ChatUserSetting(UUID userId, boolean cleanbotEnabled, Instant at) {
    this.userId = userId;
    this.cleanbotEnabled = cleanbotEnabled;
    this.updatedAt = at;
  }

  /**
   * 클린챗 켜짐을 바꾸고 변경 시각을 남긴다.
   *
   * @param enabled 클린챗 켜짐
   * @param at 변경 시각
   */
  public void changeCleanbot(boolean enabled, Instant at) {
    this.cleanbotEnabled = enabled;
    this.updatedAt = at;
  }
}
