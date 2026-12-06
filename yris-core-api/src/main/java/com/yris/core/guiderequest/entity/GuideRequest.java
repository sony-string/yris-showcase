package com.yris.core.guiderequest.entity;

import jakarta.persistence.Column;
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
 * 가이드 준비 중 작품에 들어온 요청 한 건 — 회원 칸과 방문자 칸 중 정확히 하나가 찬다.
 *
 * <p>생성 메서드를 두지 않는다. 넣기는 부분 유일 인덱스를 중재자로 쓰는 네이티브 upsert 만 하고({@link
 * com.yris.core.guiderequest.repository.GuideRequestRepository}), 엔티티는 파기 잡의 벌크 삭제가 타는 매핑으로만 쓴다.
 *
 * <p>작품·계정을 연관이 아니라 스칼라 번호로 든다 — 작품은 curation, 계정은 users 도메인의 엔티티라 도메인 경계를 넘는 연관을 만들지 않는다.
 */
@Entity
@Table(name = "guide_request")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuideRequest {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  @Column(name = "user_id")
  private Long userId;

  @Column(name = "visitor_id")
  private UUID visitorId;

  /** 요청 시각이자 비회원 행 파기 기산. 원천은 DB {@code DEFAULT now()}다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
