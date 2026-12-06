package com.yris.core.users.entity;

import com.yris.core.common.UserKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사용자 계정 (ARCH §4 ①).
 *
 * <p>soft-delete다 — {@code deletedAt}이 NULL이면 활성, 세팅되면 탈퇴이고 그 값이 30일 파기 스케줄러의 기준 시각을 겸한다(D-15 7항 ·
 * §6 D-1). 재가입은 상태 복귀가 아니라 <b>새 행</b>이다(FR-13) — 그래서 탈퇴를 되돌리는 메서드가 없다.
 *
 * <p><b>담는 것은 인증 정체성뿐</b>이다: OAuth로 받은 이름·사진 · {@code uid} · soft-delete. 생년월일·국가·성별·언어·닉네임은 1:1 분리
 * 테이블 {@code user_profiles}가 소유한다(§6 D-11) — 인증 정체성과 선택 프로필의 수명·수정 경로를 섞지 않기 위해서다. 이메일은 {@link
 * UserEmail}이 소유한다 — 주소가 바뀌어도 옛 주소를 이력으로 남겨야 해서 컬럼이 아니라 행이다.
 *
 * <p>{@code uid}는 <b>대외 노출 식별자</b>다(§6 D-10) — 내부 auto-increment {@code id}는 API·로그 어디에도 나가지 않는다.
 * 발급은 가입 트랜잭션에서 서버가 하고 유니크 충돌 시 새 값으로 재발급한다({@code UserService}).
 *
 * <p>{@code kind}는 <b>읽기 전용</b>이다(ARCH-FDH-336 §4). 시스템 계정 행은 admin-api가 직접 쓰고, 가입 INSERT는 이 칸을 싣지
 * 않아 DB 기본값 {@code MEMBER}를 받는다. 그래서 같은 영속성 문맥에서 방금 저장한 엔티티의 {@code kind}는 비어 있다 — 가입 경로는 이 값을 읽지
 * 않는다.
 */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, unique = true)
  private UUID uid;

  @Column(nullable = false)
  private String name;

  private String profileImageUrl;

  @Enumerated(EnumType.STRING)
  @Column(length = 20, insertable = false, updatable = false)
  private UserKind kind;

  private Instant deletedAt;

  @Column(nullable = false)
  private Instant createdAt;

  @Column(nullable = false)
  private Instant updatedAt;

  private User(UUID uid, String name, String profileImageUrl, Instant now) {
    this.uid = uid;
    this.name = name;
    this.profileImageUrl = profileImageUrl;
    this.createdAt = now;
    this.updatedAt = now;
  }

  public static User register(UUID uid, String name, String profileImageUrl, Instant now) {
    return new User(uid, name, profileImageUrl, now);
  }

  /** 이름·사진 갱신 — 재로그인(콜백 upsert) 시점으로 갈음한다(auth.md 팀 결정 2026-07-15). 이메일은 {@link UserEmail} 몫이다. */
  public void syncProfile(String name, String profileImageUrl, Instant now) {
    this.name = name;
    this.profileImageUrl = profileImageUrl;
    this.updatedAt = now;
  }

  /**
   * 탈퇴 — 세팅하는 것은 이 컬럼 하나다(§6 D-1).
   *
   * <p>{@code credential}·{@code user_profiles}·읽음 이력 두 축은 자체 상태 컬럼 없이 부모인 이 행을 따른다 — 삭제 상태의 정본이 한
   * 곳이라 판정 경로가 하나로 줄어든다. 이미 탈퇴한 계정에 다시 걸어 시각을 덮지 않는다.
   */
  public void withdraw(Instant now) {
    if (deletedAt == null) {
      this.deletedAt = now;
      this.updatedAt = now;
    }
  }

  public boolean isActive() {
    return deletedAt == null;
  }
}
