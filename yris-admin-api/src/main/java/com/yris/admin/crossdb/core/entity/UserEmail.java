package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.user_email} — 회원 이메일 행. 어드민은 읽기만 한다.
 *
 * <p>문의는 계정이 아니라 <strong>접수 당시의 이 행</strong>을 가리킨다. 그래서 주소가 바뀐 뒤에 문의를 열어도 그때 연락받기로 한 주소가 보인다 — 지금
 * 주소가 아니다.
 */
@Entity
@Immutable
@Table(name = "user_email")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserEmail {

  @Id private Long id;

  @Column(name = "user_id")
  private Long userId;

  @Column(name = "credential_id")
  private Long credentialId;

  @Column(name = "email")
  private String email;

  @Column(name = "verified")
  private boolean verified;

  /** {@code null}이면 그 자격 증명의 현재 주소다. 회원 관리의 이메일 검색·상세는 현재 행만 본다(SD-2). */
  @Column(name = "replaced_at")
  private Instant replacedAt;
}
