package com.yris.cowatch.slacknotify.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 같이보기 Slack 알림 스위치(FDH-300). 서비스 전체에 한 행이고 알림마다 칸이 하나다.
 *
 * <p>어드민이 바꾸고 이 앱은 읽기만 한다.
 */
@Entity
@Table(name = "slack_notify_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlackNotifyConfig {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 새로 저장된 채팅 메시지마다 알린다. */
  @Column(name = "chat_enabled")
  private boolean chatEnabled;

  /** 방이 만들어질 때·끝날 때 알린다. */
  @Column(name = "room_enabled")
  private boolean roomEnabled;

  /** 방에 새 참여가 생길 때마다 알린다. */
  @Column(name = "join_enabled")
  private boolean joinEnabled;
}
