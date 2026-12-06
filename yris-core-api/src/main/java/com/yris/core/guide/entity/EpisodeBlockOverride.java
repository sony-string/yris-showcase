package com.yris.core.guide.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * 회차 예외 구성 한 행 — <strong>이 행의 있음이 곧 「상속 아님」이다</strong>.
 *
 * <p>서빙이 층을 고르는 기준이 항목 수가 아니라 이 행의 존재인 이유가 그것이다. 항목이 0개인 구성 행은 「이 회차엔 아무 블록도 세우지 않는다」이지 「작품 기본을
 * 따른다」가 아니다.
 *
 * <p>상속 복귀는 어드민이 이 행을 지우는 것이고 항목은 연쇄 삭제로 함께 사라진다 — 그 다음 조회부터 작품 기본이 적용된다.
 */
@Entity
@Getter
@Immutable
@Table(name = "episode_block_override")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodeBlockOverride {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "episode_id")
  private Long episodeId;
}
