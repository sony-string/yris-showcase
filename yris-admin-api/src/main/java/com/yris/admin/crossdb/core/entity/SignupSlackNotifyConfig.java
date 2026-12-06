package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.signup_slack_notify_config} — 회원가입 Slack 알림 스위치. 서비스 전체 한 행이다(SPEC-FDH-300 §5).
 *
 * <p>표의 소유자는 core-api다(D-37 5항). 행은 그 마이그레이션이 꺼진 채로 심고, 어드민은 {@code enabled}만 바꾼다 — 넣지도 지우지도 않으므로
 * 생성 메서드가 없다. core-api 서버는 이 값을 읽은 뒤 1분이 지나야 다시 읽는다.
 */
@Entity
@Table(name = "signup_slack_notify_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignupSlackNotifyConfig {

  /** 유일한 행 — 표가 {@code CHECK (id = 1)}로 이 하나만 허용한다. */
  public static final short ROW_ID = 1;

  @Id private short id;

  @Column(name = "enabled", nullable = false)
  private boolean enabled;

  public void changeEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
