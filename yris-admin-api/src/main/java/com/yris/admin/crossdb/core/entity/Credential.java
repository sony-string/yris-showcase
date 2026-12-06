package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.credential} — 소셜 자격 증명. 어드민은 회원 상세의 로그인 수단을 보이려고 읽기만 한다.
 *
 * <p>{@code provider_user_id}는 매핑하지 않는다 — 회원 관리 상세에 보이지 않는 칸이고(SD-3), 매핑이 없으면 실수로라도 읽히지 않는다.
 */
@Entity
@Immutable
@Table(name = "credential")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Credential {

  @Id private Long id;

  @Column(name = "user_id")
  private Long userId;

  /** {@code GOOGLE}·{@code KAKAO}·{@code NAVER} — 저장값 그대로 내린다. */
  @Column(name = "provider")
  private String provider;
}
