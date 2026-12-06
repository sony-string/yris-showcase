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
 * 쿠루미 이벤트 훈수 댓글 한 건 — 회원 칸과 비회원 이름 칸 중 정확히 하나가 찬다.
 *
 * <p>회원 댓글은 이름을 들지 않는다. 표시할 때마다 users 도메인에서 지금 닉네임을 읽는다. 계정은 연관이 아니라 스칼라 번호로 든다 — 계정은 users 도메인의
 * 엔티티라 도메인 경계를 넘는 연관을 만들지 않는다.
 *
 * <p>게임 결과(게임·결과 코드)는 두 칸이 함께 차거나 함께 빈다. 엔티티는 문자열로 들고, 게임 이름으로 바꾸는 것은 서비스 몫이다 — 서비스 입출력 계약의 타입을
 * 엔티티가 참조하지 않는다.
 *
 * <p>신고 수와 가림은 엔티티 메서드로 바꾸지 않는다. 서로 다른 신고자가 동시에 신고해도 수가 빠지지 않도록 저장소의 원자적 UPDATE 한 문장이 올린다.
 */
@Entity
@Table(name = "event_kurumi_comment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class KurumiComment {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "user_id")
  private Long userId;

  @Column(name = "guest_name", length = 12)
  private String guestName;

  @Column(name = "content", nullable = false, length = 300)
  private String content;

  /** 쓴 화면의 게임 — {@code TRADE} | {@code QUIZ}. 결과 없이 쓴 댓글은 null. */
  @Column(name = "result_game", length = 8)
  private String resultGame;

  /** 그 게임의 공유 주소 값 — 결과 없이 쓴 댓글은 null. */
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

  private KurumiComment(
      Long userId, String guestName, String content, String resultGame, String resultCode) {
    this.userId = userId;
    this.guestName = guestName;
    this.content = content;
    this.resultGame = resultGame;
    this.resultCode = resultCode;
  }

  /** 회원 댓글 — 게임 결과가 없으면 두 칸 모두 null 이다. */
  public static KurumiComment byMember(
      long userId, String content, String resultGame, String resultCode) {
    return new KurumiComment(userId, null, content, resultGame, resultCode);
  }

  /** 비회원 댓글 — 입력한 이름이 유일한 표시 이름이다. 게임 결과가 없으면 두 칸 모두 null 이다. */
  public static KurumiComment byGuest(
      String guestName, String content, String resultGame, String resultCode) {
    return new KurumiComment(null, guestName, content, resultGame, resultCode);
  }

  public boolean isByMember() {
    return userId != null;
  }

  /** 이 회원이 쓴 댓글인가 — 비회원 댓글은 누구의 것도 아니다. */
  public boolean isWrittenBy(long memberId) {
    return userId != null && userId == memberId;
  }
}
