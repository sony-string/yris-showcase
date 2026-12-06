package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.users} — 회원 계정. 어드민은 문의 제출자와 회원 관리 목록·상세를 표시하려고 읽기만 한다.
 *
 * <p>내부 식별자를 화면에 내리지 않는다 — 대외 식별자는 {@code uid}다. {@code deletedAt}이 찍힌 계정(탈퇴 대기)은 제출자 정보를 싣지 않고 회원
 * 관리에서도 다루지 않으므로 이 열이 표시 판정의 입력이다.
 *
 * <p>{@code name}은 문의 화면이 쓴다. 회원 관리 조회는 필요한 칸만 고르는 프로젝션이라 이 칸을 고르지 않는다(SD-3).
 *
 * <p>{@code kind}는 계정 종류다 — {@code MEMBER}(회원) · {@code SYSTEM}(어드민이 만든 봇 시스템 계정, ARCH-FDH-336 §4).
 * 회원 화면은 {@code SYSTEM}을 빼고(LD-6), 시스템 계정 행 쓰기는 {@code SystemAccountRepository}의 네이티브 문장이 한다 — 이
 * 엔티티는 읽기 전용 그대로다.
 */
@Entity
@Immutable
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

  @Id private Long id;

  @Column(name = "uid")
  private UUID uid;

  @Column(name = "name")
  private String name;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  /** 가입 시각 — 회원 관리 목록의 정렬 기준이자 「가입일」이다. */
  @Column(name = "created_at")
  private Instant createdAt;

  /** 계정 종류 — {@code MEMBER}·{@code SYSTEM}(core V29, DB CHECK 가 유일한 검사). */
  @Column(name = "kind")
  private String kind;

  public boolean isActive() {
    return deletedAt == null;
  }
}
