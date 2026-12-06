package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.slack_notify_config} — 같이보기 Slack 알림 스위치. 서비스 전체 한 행이고 알림마다 칸이
 * 하나다(SPEC-FDH-300 §5).
 *
 * <p>표의 소유자는 cowatch-api다(D-37 5항). 행은 그 마이그레이션이 모두 꺼진 채로 심고, 어드민은 칸 값만 바꾼다 — 넣지도 지우지도 않으므로 생성 메서드가
 * 없다(GRANT도 {@code SELECT, UPDATE}뿐이다). cowatch-api 서버는 이 행을 읽은 뒤 1분이 지나야 다시 읽는다.
 */
@Entity
@Table(name = "slack_notify_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlackNotifyConfig {

  /** 유일한 행 — 표가 {@code CHECK (id = 1)}로 이 하나만 허용한다. */
  public static final short ROW_ID = 1;

  @Id private short id;

  /** 채팅 알림. */
  @Column(name = "chat_enabled", nullable = false)
  private boolean chatEnabled;

  /** 방 생성·종료 알림. */
  @Column(name = "room_enabled", nullable = false)
  private boolean roomEnabled;

  /** 방 참여 알림. */
  @Column(name = "join_enabled", nullable = false)
  private boolean joinEnabled;

  public void changeChatEnabled(boolean enabled) {
    this.chatEnabled = enabled;
  }

  public void changeRoomEnabled(boolean enabled) {
    this.roomEnabled = enabled;
  }

  public void changeJoinEnabled(boolean enabled) {
    this.joinEnabled = enabled;
  }
}
