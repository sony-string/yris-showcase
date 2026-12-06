package com.yris.cowatch.chat.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 신고 제한 설정 — 제한 시간 안에 한 신고자가 접수시킬 수 있는 신고 수. 서비스 전체에 한 행이다.
 *
 * <p>운영자가 RDS에서 직접 바꾸고 앱은 요청마다 읽기만 한다. 허용 범위는 테이블 {@code CHECK}가 지킨다.
 */
@Entity
@Table(name = "chat_report_limit")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatReportLimit {

  /** 설정 행의 id — 테이블이 {@code id = 1}만 허용한다. */
  public static final short ID = 1;

  @Id private Short id;

  /** 제한 시간(ms). */
  private int windowMs;

  /** 제한 시간 안에 접수시킬 수 있는 최대 수. */
  private int maxCount;
}
