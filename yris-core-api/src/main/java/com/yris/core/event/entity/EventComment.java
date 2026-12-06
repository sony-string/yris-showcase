package com.yris.core.event.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;

/**
 * 이벤트 댓글 한 건 — 이벤트 키 하나에 속하고, 회원 칸과 비회원 이름 칸 중 정확히 하나가 찬다.
 *
 * <p>이벤트 키는 이벤트 페이지 주소의 마지막 칸(예: {@code hero-rank})이다. 댓글을 받는 키인지는 서비스가 보고, 엔티티는 받은 키를 그대로 든다.
 *
 * <p>회원 댓글은 이름을 들지 않는다. 표시할 때마다 users 도메인에서 지금 닉네임을 읽는다. 계정은 연관이 아니라 스칼라 번호로 든다 — 계정은 users 도메인의
 * 엔티티라 도메인 경계를 넘는 연관을 만들지 않는다.
 *
 * <p>게임 결과(게임·결과 코드)는 두 칸이 함께 차거나 함께 빈다. 게임 이름의 뜻은 화면이 읽으므로 서버는 문자열 그대로 든다.
 *
 * <p>신고 수와 가림은 엔티티 메서드로 바꾸지 않는다. 서로 다른 신고자가 동시에 신고해도 수가 빠지지 않도록 저장소의 원자적 UPDATE 한 문장이 올린다.
 */
@Entity
@Table(name = "event_comment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventComment {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "event_key", nullable = false, length = 32)
  private String eventKey;

  @Column(name = "user_id")
  private Long userId;

  @Column(name = "guest_name", length = 12)
  private String guestName;

  @Column(name = "content", nullable = false, length = 300)
  private String content;

  /** 쓴 화면의 게임 이름(예: {@code exam}). 결과 없이 쓴 댓글은 null. */
  @Column(name = "result_game", length = 16)
  private String resultGame;

  /** 그 게임의 결과 코드 — 결과 없이 쓴 댓글은 null. */
  @Column(name = "result_code", length = 64)
  private String resultCode;

  @Column(name = "report_count", nullable = false)
  private int reportCount;

  @Column(name = "hidden", nullable = false)
  private boolean hidden;

  /**
   * 작성 시각. 원천은 DB {@code DEFAULT now()}다 — INSERT 에서 이 칸을 빼고, 넣은 직후 Hibernate 가 DB 값을 읽어 채운다({@link
   * Generated}). 쓰기 응답이 같은 시각을 바로 실어야 해서다.
   */
  @Generated
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  private EventComment(
      String eventKey,
      Long userId,
      String guestName,
      String content,
      String resultGame,
      String resultCode) {
    this.eventKey = eventKey;
    this.userId = userId;
    this.guestName = guestName;
    this.content = content;
    this.resultGame = resultGame;
    this.resultCode = resultCode;
  }

  /** 회원 댓글 — 게임 결과가 없으면 두 칸 모두 null 이다. */
  public static EventComment byMember(
      String eventKey, long userId, String content, String resultGame, String resultCode) {
    return new EventComment(eventKey, userId, null, content, resultGame, resultCode);
  }

  /** 비회원 댓글 — 입력한 이름이 유일한 표시 이름이다. 게임 결과가 없으면 두 칸 모두 null 이다. */
  public static EventComment byGuest(
      String eventKey, String guestName, String content, String resultGame, String resultCode) {
    return new EventComment(eventKey, null, guestName, content, resultGame, resultCode);
  }

  public boolean isByMember() {
    return userId != null;
  }

  /** 이 회원이 쓴 댓글인가 — 비회원 댓글은 누구의 것도 아니다. */
  public boolean isWrittenBy(long memberId) {
    return userId != null && userId == memberId;
  }
}
