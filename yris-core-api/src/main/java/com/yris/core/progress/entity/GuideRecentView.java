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
 * 읽음 이력 — 최근 조회 축의 <b>이벤트 한 건</b> (ARCH §4 ④).
 *
 * <p>구조는 {@link GuideProgress}와 같다(누적 이벤트 로그 · {@code episodeId} · {@code createdAt}). 그래도 클래스가 갈라져
 * 있는 것이 <b>축 독립</b>의 코드 경계다(D-40 · FR-8) — 대소 제약이 없어 최근 조회가 진행도보다 앞서도 정상이고(예: 진행도 S1·3화, 최근 조회
 * S2·5화), 어느 축의 쓰기도 다른 축을 건드리지 않는다.
 *
 * <p>{@code createdAt}은 <b>조회 성립 시각</b>(서버 시각 — §6 D-7)이다. 클라이언트 시각이 들어오는 곳은 동기화 병합뿐이고, 거기서도 미래 값은
 * 서버 시각으로 캡한다(§6 D-4).
 */
@Entity
@Table(name = "guide_recent_view")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuideRecentView {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false)
  private Long userId;

  @Column(nullable = false)
  private Long episodeId;

  /** 조회 성립 시각 — 이어보기 정렬 1그룹의 키(§6 D-8). */
  @Column(nullable = false)
  private Instant createdAt;

  private GuideRecentView(Long userId, Long episodeId, Instant createdAt) {
    this.userId = userId;
    this.episodeId = episodeId;
    this.createdAt = createdAt;
  }

  public static GuideRecentView record(Long userId, Long episodeId, Instant createdAt) {
    return new GuideRecentView(userId, episodeId, createdAt);
  }
}
