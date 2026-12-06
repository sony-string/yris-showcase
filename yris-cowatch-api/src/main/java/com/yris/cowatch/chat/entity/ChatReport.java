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
 * 채팅 신고 한 건. 메시지는 DynamoDB 채팅 항목을 {@code (roomId, messageId)}로만 가리키고 본문을 복사하지 않는다.
 *
 * <p>행은 저장 뒤 바뀌지 않는다. 저장은 중복을 DB가 거르는 네이티브 INSERT로만 하므로({@code ChatReportRepository}) 이 엔티티는 읽기용이다.
 */
@Entity
@Table(name = "chat_report")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatReport {

  @Id private Long id;

  private String roomId;

  private String messageId;

  /** 피신고자 — 채팅 항목의 작성자. */
  private UUID reportedUserId;

  private UUID reporterUserId;

  /** 사유 코드({@code ReportReason} 이름). */
  private String reason;

  /** 직접 입력 사유 — 기타일 때만 있다. */
  private String reasonText;

  /** 접수 시각 — DB가 채운다. */
  private Instant createdAt;
}
