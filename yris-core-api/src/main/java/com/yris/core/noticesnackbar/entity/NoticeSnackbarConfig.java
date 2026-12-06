package com.yris.core.noticesnackbar.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 설문 공지 스낵바 설정 — 서비스 전체에 한 행이다(core-web #237). 어드민이 바꾸고 이 앱은 읽기만 한다. */
@Entity
@Getter
@Table(name = "notice_snackbar_config")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NoticeSnackbarConfig {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 켜기/끄기 스위치. */
  private boolean enabled;

  /** 공지 문구(한국어 한 칸) — 비어 있을 수 있다. */
  private String message;

  /** 「참여하기」 이동 주소 — 비어 있을 수 있다. */
  private String url;

  /** 문구나 주소가 실제로 바뀐 시각 — 켜기/끄기는 바꾸지 않는다. 화면 닫힘 기억 키의 한 쪽이다. */
  @Column(name = "content_updated_at")
  private Instant contentUpdatedAt;

  /** 공지가 보이는 상태인가 — 켜져 있고 문구·주소가 둘 다 비어 있지 않다(공백만 든 값도 빈 것). */
  public boolean isShowable() {
    return enabled && hasText(message) && hasText(url);
  }

  private static boolean hasText(String value) {
    return value != null && !value.isBlank();
  }
}
