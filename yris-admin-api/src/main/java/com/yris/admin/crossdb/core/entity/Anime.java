package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.anime} — 작품 축. 어드민이 이 표를 직접 만들고 지운다.
 *
 * <p><strong>등록이 만드는 것은 «식별자만 든 최소 레코드»다</strong>(ARCH-FDH-135 §4 · PRD FR-1). 제목·장르·커버·회차수가 전부 비어
 * 있고, 채우는 주체가 각각 다르다 — 제목은 파이프라인(FDH-146), 회차수는 가이드 생성 잡, 커버는 이 스토리의 설정 편집 화면(FDH-173), 장르는 값을 소비하는
 * 스토리가 어휘와 함께 가져간다(PRD 비목표).
 *
 * <p>작품 식별자를 발급하는 것이 이 INSERT의 목적이다. 그 번호로 파이프라인 등록 계약을 호출하므로 <strong>core가 먼저 커밋</strong>돼야 한다(§6
 * D-2 · {@code cross-database.md} §4-4 규칙 2 — 가리켜질 쪽이 먼저다).
 *
 * <p><strong>setter를 두지 않는다.</strong> 이 스토리가 바꾸는 필드는 커버 키 하나뿐이고, 그것도 «올린다»는 의미를 이름이 지도록 {@link
 * #attachCover(String)}로 연다(구조 룰 4 — entity에 public setter 금지).
 */
@Entity
@Table(name = "anime")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Anime {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /**
   * 제목 번역 행 포인터. {@code NOT NULL UNIQUE}라 부모마다 자기 행을 하나씩 갖는다(fresh-mint 1:1).
   *
   * <p>연관이 아니라 식별자로 든다 — 어드민은 이 행의 <em>내용</em>을 읽지도 쓰지도 않고(제목을 저장하지 않는다) 만들 때 한 번 가리킬 뿐이다. 연관으로 두면
   * 필요 없는 조인과 lazy 프록시가 따라온다.
   */
  @Column(name = "title_translation_id", nullable = false, updatable = false)
  private Long titleTranslationId;

  @Column(name = "genre_code")
  private String genreCode;

  @Column(name = "total_episodes")
  private Integer totalEpisodes;

  /**
   * S3 키다 — 완성 URL이 아니다(FDH-9 SD-64 · ARCH §6 D-5).
   *
   * <p>등록 시점에는 {@code NULL}이다. 그 상태를 표현할 수 있게 된 것이 {@code yris-core-api} V9이며(그 전에는 {@code NOT
   * NULL}이라 최소 레코드 INSERT 자체가 실패했다), 「커버 없음」을 빈 문자열이 아니라 NULL로 두는 이유도 거기 적혀 있다.
   */
  @Column(name = "cover_asset_key")
  private String coverAssetKey;

  @Enumerated(EnumType.STRING)
  @Column(name = "publish_status", nullable = false)
  private AnimePublishStatus publishStatus;

  /**
   * 메타 게시가 마지막으로 성공한 시각 — <strong>{@code NULL}이 계약이다</strong>.
   *
   * <p>{@code NULL}은 「이 작품의 시즌·회차 축을 한 번도 적재한 적이 없다」는 뜻이고, 그 사실이 곧 블록 게시 차단({@code
   * meta-not-published})의 근거다(ARCH-FDH-146 §4.3 불변식 2). 기본값을 두면 그 구분이 사라지므로 소유 레포의 DDL에도 {@code
   * DEFAULT}가 없다.
   *
   * <p><strong>«행이 마지막으로 바뀐 시각»이 아니다.</strong> 커버 교체·작품 숨기기가 함께 갱신하는 순간 위 판정이 조용히 무너진다 — 그래서 이 값을
   * 옮기는 경로는 {@link #markMetaPublished(Instant)} 하나뿐이다.
   */
  @Column(name = "meta_published_at")
  private Instant metaPublishedAt;

  /**
   * 사용자 사이트 작품 목록 강조 — {@code null}이 «강조 없음»이다.
   *
   * <p>한 칸이라 두 강조가 동시에 켜질 수 없다. 켜고 끄는 일은 어드민이 손으로만 하고, 자동 판정은 없다. 화면에 실제로 보일지(가이드 준비 중이면 무시)는 읽는 쪽인
   * core-api가 정한다 — 여기 값은 어드민이 고른 그대로다.
   */
  @Column(name = "list_badge")
  private AnimeListBadge listBadge;

  private Anime(Long titleTranslationId) {
    this.titleTranslationId = titleTranslationId;
    this.publishStatus = AnimePublishStatus.closed;
  }

  /**
   * 식별자만 든 최소 레코드.
   *
   * <p>게시 상태가 {@code closed}로 시작하는 것은 노출 제어가 서빙 계층의 일이기 때문이다(FDH-9 SD-65) — 등록됐다고 사용자에게 보이면 안 된다.
   *
   * @param titleTranslationId 같은 트랜잭션에서 방금 만든 빈 번역 행의 식별자
   */
  public static Anime minimal(Long titleTranslationId) {
    return new Anime(titleTranslationId);
  }

  /**
   * 커버 키를 새 값으로 바꾼다.
   *
   * <p>키가 콘텐츠 주소라(FDH-9 SD-64) 같은 바이트를 다시 올리면 같은 키가 오고, 바이트가 다르면 새 키가 온다. 어느 쪽이든 <strong>여기 들어오는 값은
   * 저장소가 반환한 최종 키</strong>이며 앱이 조립한 것이 아니다.
   */
  public void attachCover(String coverAssetKey) {
    this.coverAssetKey = coverAssetKey;
  }

  /**
   * 메타 게시 성공 시각을 현재 시각으로 덮는다 — 재실행마다 갱신되는 유일한 칸이다.
   *
   * <p>메타 게시는 «없던 시즌·회차만 INSERT»라 기존 행을 하나도 UPDATE하지 않는데(ARCH §6 D-4), 이 한 칸만 예외다. 늘어난 것이 없는 재실행도
   * 시각은 갱신한다 — 이 값이 답하는 질문이 «몇 건이 들어갔나»가 아니라 «언제 기준의 수집분까지 맞춰 봤나»이기 때문이다.
   *
   * <p>같은 트랜잭션에서 시즌·회차 INSERT와 함께 커밋된다(D-6). 경계가 갈리면 «행은 들어갔는데 시각은 안 찍힘»이 표현 가능해지고, 그 상태는 화면에서
   * «미적재»로 보여 블록 게시가 영영 막힌다.
   */
  public void markMetaPublished(Instant publishedAt) {
    this.metaPublishedAt = publishedAt;
  }

  /**
   * 작품 축의 노출을 여닫는다 — <strong>이 축 하나만</strong> 바꾼다.
   *
   * <p>회차 축으로 전파하지 않는다(SD-6 · FR-17). 두 축이 독립이라야 «다시 열면 숨기기 전의 회차별 값이 그대로 돌아온다»가 성립한다 — 전파하면 닫을 때
   * 회차 값이 덮여 사라지고, 그 사실은 다시 열어 본 뒤에야 드러난다.
   *
   * <p>게시본(DynamoDB)도 건드리지 않는다. 노출 축과 게시본은 다른 축이고, 이 값이 {@code closed}인 동안에도 게시본은 그대로 남는다.
   */
  public void changeVisibility(AnimePublishStatus publishStatus) {
    this.publishStatus = publishStatus;
  }

  /**
   * 목록 강조를 바꾼다 — <strong>이 칸 하나만</strong> 바꾼다. {@code null}이면 강조를 끈다.
   *
   * <p>공개 상태와 무관하다. 닫힌 작품에 미리 켜 두고 공개할 수 있어야 하고, 강조를 바꿨다고 노출이 바뀌어서도 안 된다.
   */
  public void changeListBadge(AnimeListBadge listBadge) {
    this.listBadge = listBadge;
  }
}
