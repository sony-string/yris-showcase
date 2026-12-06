package com.yris.admin.crossdb.core.entity;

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

/**
 * {@code yris_core.policy} — 정책 하나({@code privacy-policy}·{@code terms}). 스키마 소유자는 core-api 다.
 *
 * <p>어드민은 이 행을 «지금 시행»·삭제의 잠금 대상으로 쓰고(LD-2), 없으면 「새 버전」이 {@code ON CONFLICT DO NOTHING}으로 만든다 — 그래서
 * 이 엔티티에는 생성자가 없다({@code PolicyRepository#insertIfAbsent}).
 */
@Entity
@Table(name = "policy")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Policy {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "slug", nullable = false, updatable = false)
  private String slug;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;
}
