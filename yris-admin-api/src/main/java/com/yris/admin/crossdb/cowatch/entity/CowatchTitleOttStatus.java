package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.cowatch_title_ott_status} — 작품 × OTT 하나의 마지막 다시 수집 결과(SPEC-FDH-409-admin
 * §5.4, LD-12).
 *
 * <p><strong>읽기 전용으로만 쓴다.</strong> 쓰기는 저장소의 {@code INSERT … ON CONFLICT DO UPDATE} 하나로 한다 — 같은
 * 트랜잭션에서 이 엔티티를 먼저 읽고 upsert하면 영속 컨텍스트의 옛 값이 남으므로 쓰기 경계는 upsert 뒤에만 읽는다.
 *
 * <p>{@code last_error_stage}는 그 OTT 이름이다. 한 OTT의 성공은 다른 OTT 행을 건드리지 않는다(SC-5).
 */
@Entity
@Table(name = "cowatch_title_ott_status")
@IdClass(CowatchTitleOttStatus.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchTitleOttStatus {

  @Id
  @Column(name = "cowatch_title_id", nullable = false, updatable = false)
  private long cowatchTitleId;

  @Id
  @Enumerated(EnumType.STRING)
  @Column(name = "provider", nullable = false, updatable = false)
  private Provider provider;

  @Column(name = "last_error_stage", insertable = false, updatable = false)
  private String lastErrorStage;

  @Column(name = "last_error_code", insertable = false, updatable = false)
  private String lastErrorCode;

  @Column(name = "last_error_message", insertable = false, updatable = false)
  private String lastErrorMessage;

  @Column(name = "last_error_at", insertable = false, updatable = false)
  private Instant lastErrorAt;

  @Column(name = "last_collected_at", insertable = false, updatable = false)
  private Instant lastCollectedAt;

  /** 복합 키 (작품, OTT). */
  @EqualsAndHashCode
  @NoArgsConstructor
  public static class Key implements Serializable {

    @Serial private static final long serialVersionUID = 1L;

    private long cowatchTitleId;
    private Provider provider;

    public Key(long cowatchTitleId, Provider provider) {
      this.cowatchTitleId = cowatchTitleId;
      this.provider = provider;
    }
  }
}
