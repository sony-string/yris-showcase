package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.discord_config} — 디스코드 초대 링크·편성 이벤트 스위치. 서비스 전체 한 행이다(SPEC-FDH-404 §5).
 *
 * <p>표의 소유자는 cowatch-api다(D-37 5항). 행은 그 마이그레이션이 링크 없음·스위치 꺼짐으로 심고, 어드민은 칸 값만 바꾼다 — 넣지도 지우지도 않으므로
 * 생성 메서드가 없다(GRANT도 {@code SELECT, UPDATE}뿐이다).
 */
@Entity
@Table(name = "discord_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DiscordConfig {

  /** 유일한 행 — 표가 {@code CHECK (id = 1)}로 이 하나만 허용한다. */
  public static final short ROW_ID = 1;

  @Id private short id;

  /** 사이트 네비 「디스코드」가 가는 초대 링크. 없으면 그 칸을 그리지 않는다. */
  @Column(name = "invite_url")
  private String inviteUrl;

  /** 편성을 디스코드 서버 이벤트로 올리기. */
  @Column(name = "events_enabled", nullable = false)
  private boolean eventsEnabled;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  public void changeInviteUrl(String inviteUrl, Instant now) {
    this.inviteUrl = inviteUrl;
    this.updatedAt = now;
  }

  public void changeEventsEnabled(boolean enabled, Instant now) {
    this.eventsEnabled = enabled;
    this.updatedAt = now;
  }
}
