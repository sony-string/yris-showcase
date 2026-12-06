package com.yris.core.users.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 회원 이메일 — 자격 증명이 준 주소의 이력이다.
 *
 * <p>자격 증명마다 {@code replacedAt}이 비어 있는 <b>현재 행</b>이 하나 있고, 주소가 바뀌면 그 행에 교체 시각을 찍어 옛 행으로 남긴 뒤 새 현재
 * 행을 세운다. 옛 행을 지우지 않는 것은 문의가 접수 당시의 주소를 계속 가리켜야 하기 때문이다 — 옛 행은 계정 수명 동안 남고 계정 파기 때 함께 지워진다.
 *
 * <p>인증 여부는 프로바이더가 준 신호 그대로이고 <b>같은 주소에서는 오르기만 한다</b>. 같은 주소의 인증이 취소되는 경로는 사실상 없어 내려간 응답은 응답 오류로 보고
 * 무시한다 — 그래서 내리는 메서드가 없다. "인증됐으면 인증 시각이 있다"는 불변식은 이 클래스가 먼저 지키고 DB CHECK가 뒤를 받친다.
 */
@Entity
@Table(name = "user_email")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserEmail {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "credential_id", nullable = false)
  private Credential credential;

  @Column(nullable = false, length = 320)
  private String email;

  @Column(nullable = false)
  private boolean verified;

  private Instant verifiedAt;

  private Instant replacedAt;

  /**
   * 행 생성 시각. 원천은 DB {@code DEFAULT now()}다 — {@code insertable = false}가 아니면 Hibernate가 INSERT에
   * NULL을 실어 {@code NOT NULL} 위반으로 터진다.
   */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /** 로그인 동기화 시각. INSERT 시점 값은 DB {@code DEFAULT now()}가 채우고, 동기화·교체 때는 이 클래스가 찍는다. */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;

  private UserEmail(User user, Credential credential, String email, boolean verified, Instant now) {
    this.user = user;
    this.credential = credential;
    this.email = email;
    this.verified = verified;
    this.verifiedAt = verified ? now : null;
  }

  /** 새 현재 행 — 받은 인증 여부를 그대로 담고, 미인증이면 인증 시각을 비워 둔다. */
  public static UserEmail issue(
      User user, Credential credential, String email, boolean verified, Instant now) {
    return new UserEmail(user, credential, email, verified, now);
  }

  /**
   * 같은 주소의 인증 여부 올림 — 미인증일 때만 인증과 인증 시각을 찍는다.
   *
   * <p>이미 인증된 행의 인증 시각을 덮지 않는다. 인증 시각은 "지금의 인증 상태가 시작된 시각"이라 재로그인마다 밀리면 뜻을 잃는다.
   */
  public void upgradeVerified(Instant now) {
    if (!verified) {
      this.verified = true;
      this.verifiedAt = now;
    }
  }

  /** 로그인 동기화 시각을 찍는다 — 주소·인증 여부가 그대로여도 동기화가 일어난 사실은 남긴다. */
  public void markSynced(Instant now) {
    this.updatedAt = now;
  }

  /** 주소가 바뀌어 옛 행이 된다. 이미 옛 행이면 교체 시각을 덮지 않는다. */
  public void markReplaced(Instant now) {
    if (replacedAt == null) {
      this.replacedAt = now;
      this.updatedAt = now;
    }
  }
}
