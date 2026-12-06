package com.yris.cowatch.block.entity;

import jakarta.persistence.Entity;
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
 * 차단 한 건 — 행의 존재가 곧 차단이다. 만든 뒤 바뀌지 않는다.
 *
 * <p>쓰기·조회는 {@code UserBlockRepository}의 네이티브 쿼리로 한다. 두 사용자 UID는 core {@code users.uid}의 논리 참조다(외래키
 * 없음 — cowatch에는 사용자 테이블이 없다).
 */
@Entity
@Table(name = "user_block")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserBlock {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 차단한 사람. */
  private UUID blockerUserId;

  /** 차단당한 사람. */
  private UUID blockedUserId;

  /** 차단 시각 — DB가 채운다. */
  private Instant createdAt;

  /** 비회원을 차단한 방 — 목록이 그 방의 비회원 이름으로 푼다. 회원 차단·방을 모르는 차단은 null. */
  private String roomId;
}
