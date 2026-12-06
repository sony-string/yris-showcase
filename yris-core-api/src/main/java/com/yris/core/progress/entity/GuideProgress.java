package com.yris.core.progress.entity;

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
 * 읽음 이력 — 진행도 축의 <b>이벤트 한 건</b> (ARCH §4 ③).
 *
 * <p><b>누적 이벤트 로그</b>다: "여기까지 봤어요!" 선언마다 행이 하나 생기고 UPDATE·DELETE 경로가 없다. 현재 진행도는 저장된 값이 아니라 <b>작품별
 * 최신 행에서 파생</b>되며, "마지막 선언 승·하향 허용"(D-31)도 작품당 표시 값 단일(FR-9)도 그 파생 계층에서 성립한다. 그래서 값을 비교해 거부하거나 갱신하는
 * 메서드가 없다.
 *
 * <p>회차 참조는 {@code episodeId} 단일이다 — (작품, 시즌, 회차)는 {@code episode→season→anime} 조인으로 파생하고, 와이어의 튜플
 * 표현(D-35)과의 변환은 서버 경계가 맡는다(§6 D-5).
 *
 * <p><b>{@code userId}·{@code episodeId}를 연관이 아니라 식별자로 든다</b>: {@code users}는 다른 도메인 소유라 엔티티를 끌어오면
 * 도메인 크로스 참조가 되고(D-16 룰 ⑤), 작품 축은 아예 이 서비스의 소유가 아니다(ARCH §11 — 임시 DDL). 물리 FK는 DB가 잡는다(마이그레이션 V4).
 */
@Entity
@Table(name = "guide_progress")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuideProgress {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private Long userId;

  @Column(nullable = false)
  private Long episodeId;

  /** 선언 시각(서버 시각 · 병합은 미래 캡 — §6 D-4). 현재 값 파생·동일 이벤트 판정의 키다. */
  @Column(nullable = false)
  private Instant createdAt;

  private GuideProgress(Long userId, Long episodeId, Instant createdAt) {
    this.userId = userId;
    this.episodeId = episodeId;
    this.createdAt = createdAt;
  }

  public static GuideProgress record(Long userId, Long episodeId, Instant createdAt) {
    return new GuideProgress(userId, episodeId, createdAt);
  }
}
