package com.yris.cowatch.discord.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 디스코드 서버 연동 설정(FDH-404). 서비스 전체에 한 행이다.
 *
 * <p>어드민이 바꾸고 이 앱은 읽기만 한다.
 */
@Entity
@Table(name = "discord_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DiscordConfig {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 네비 「디스코드」 칸의 초대 주소. null이면 칸이 없다. */
  @Column(name = "invite_url")
  private String inviteUrl;

  /** 앞으로 열릴 편성을 디스코드 서버 이벤트로 올린다. */
  @Column(name = "events_enabled")
  private boolean eventsEnabled;
}
