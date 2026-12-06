package com.yris.core.policy.entity;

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
 * 정책 마스터 (ARCH §4 ⑤ · §6 D-3).
 *
 * <p>1차는 {@code privacy-policy}·{@code terms} 2행 고정이고 등록·개정은 SQL 수동이다(PRD §2 비목표). 그래서 이 엔티티에는 상태
 * 전이가 없다 — 읽기 전용에 가깝다.
 */
@Entity
@Table(name = "policy")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Policy {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, unique = true)
  private String slug;

  @Column(nullable = false)
  private Instant createdAt;

  private Policy(String slug, Instant createdAt) {
    this.slug = slug;
    this.createdAt = createdAt;
  }

  public static Policy of(String slug, Instant createdAt) {
    return new Policy(slug, createdAt);
  }
}
