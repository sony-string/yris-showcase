package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.notice_snackbar_config} — 설문 공지 스낵바(core-web #237). 서비스 전체 한 행이다.
 *
 * <p>표의 소유자는 core-api(V38)이고, 행은 그 마이그레이션이 꺼짐·빈 문구·빈 주소로 심는다. 어드민은 값만 바꾼다(행 추가·삭제 없음). 사용자 화면은
 * core-api 공개 조회가 켜짐이고 문구·주소가 둘 다 있을 때만 받는다.
 *
 * <p>{@code contentUpdatedAt}은 사용자 화면의 닫힘 기억 키다 — 문구나 주소가 실제로 바뀐 저장에서만 움직인다. 켜기/끄기는 {@code
 * updatedAt}만 바꾼다.
 */
@Entity
@Table(name = "notice_snackbar_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NoticeSnackbarConfig {

  /** 유일한 행 — 표가 {@code CHECK (id = 1)}로 이 하나만 허용한다. */
  public static final short ROW_ID = 1;

  @Id private short id;

  @Column(name = "enabled", nullable = false)
  private boolean enabled;

  /** 공지 문구 — 빈 문자열이 «아직 없음»이다(NULL 없음). */
  @Column(name = "message", nullable = false)
  private String message;

  /** 「참여하기」 이동 주소 — 빈 문자열이 «아직 없음»이다(NULL 없음). */
  @Column(name = "url", nullable = false)
  private String url;

  @Column(name = "content_updated_at", nullable = false)
  private Instant contentUpdatedAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** 켜도 사용자에게 보일 내용이 있는가 — 문구와 주소가 둘 다 있어야 한다. */
  public boolean hasContent() {
    return !message.isEmpty() && !url.isEmpty();
  }

  /**
   * 문구·주소를 적는다. 둘 중 하나라도 실제로 바뀌었을 때만 {@code contentUpdatedAt}이 움직이고, {@code updatedAt}은 늘 움직인다.
   *
   * @return 문구나 주소가 바뀌었는가
   */
  public boolean changeContent(String message, String url, Instant now) {
    boolean changed = !this.message.equals(message) || !this.url.equals(url);
    this.message = message;
    this.url = url;
    if (changed) {
      this.contentUpdatedAt = now;
    }
    this.updatedAt = now;
    return changed;
  }

  /** 스위치만 바꾼다 — 닫힘 기억 키({@code contentUpdatedAt})는 그대로다. */
  public void changeEnabled(boolean enabled, Instant now) {
    this.enabled = enabled;
    this.updatedAt = now;
  }
}
