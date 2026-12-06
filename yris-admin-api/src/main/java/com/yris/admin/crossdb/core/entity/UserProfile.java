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
 * {@code yris_core.user_profiles} — 회원 프로필. 스키마 소유자는 core-api 다.
 *
 * <p>어드민이 쓰는 칸은 닉네임·식별 코드·{@code updated_at} 셋뿐이다(ARCH-FDH-294 §4). 그래서 생년월일·성별·국가는 <strong>매핑하지
 * 않는다</strong> — 매핑이 없으면 읽을 수도 쓸 수도 없어 최소 열람(SD-3)과 «다른 칸은 쓰지 않음»이 구조로 선다.
 *
 * <p>{@code @Immutable}을 달지 않는다 — 변경이 조건부 일괄 UPDATE 한 문장이고, 불변 엔티티는 일괄 UPDATE 를 막는다. 공개 setter 는 두지
 * 않는다. 쓰기는 {@code UserProfileRepository#changeNickname} 하나다.
 *
 * <p>식별 코드는 숫자({@code BIGINT})로 저장하고 표시는 0 채움 6자리다 — 변환은 {@code NicknameRules#format} 하나뿐이다.
 */
@Entity
@Table(name = "user_profiles")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserProfile {

  @Id private Long id;

  @Column(name = "user_id", nullable = false, updatable = false)
  private Long userId;

  @Column(name = "nickname", nullable = false)
  private String nickname;

  @Column(name = "nickname_code", nullable = false)
  private Long nicknameCode;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;
}
