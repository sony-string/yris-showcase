package com.yris.core.auth.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 회원가입 Slack 알림 스위치(SPEC-FDH-300). 서비스 전체에 한 행이다.
 *
 * <p>어드민이 바꾸고 이 앱은 읽기만 한다.
 */
@Entity
@Table(name = "signup_slack_notify_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignupSlackNotifyConfig {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 켜져 있으면 가입이 끝날 때마다 알림을 보낸다. */
  private boolean enabled;
}
