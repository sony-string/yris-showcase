package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_core.episode} — 회차 축. 어드민이 <strong>만들지는 않고</strong> 제목 포인터 하나만 쓴다.
 *
 * <p>노출 설정이 이 표에 묻는 것은 둘이다: 어드민 회차 목록의 한 줄을 이루는 값들과, 회차 층 요청이 가리키는 회차가 <strong>그 작품에
 * 실재하는가</strong>. 뒤쪽이 {@code 404 episode-not-found}의 근거다.
 *
 * <p>회차 메타 교정(FDH-139)이 여기에 쓰기를 하나 더한다 — 제목 번역 포인터다. <strong>행을 만들거나 지우지는 않는다</strong>: 회차 축을 세우는
 * 것은 메타 게시의 일이고, 이 화면은 그 뒤에 값을 따라잡게 할 뿐이라 대상 회차가 없으면 만들지 않고 건너뛴다.
 *
 * <p>{@link #animeId}는 비정규화된 작품 직접 참조다 — 목록을 만들 때 시즌을 거치지 않고 바로 걸 수 있고, {@link #absoluteNumber}의
 * 유일성 스코프이기도 하다. 시즌을 조인하는 것은 시즌 번호·시즌 필터가 필요할 때뿐이다.
 *
 * <p>회차 게시(FDH-183)가 그 사정을 두 방향으로 넓힌다 — <strong>메타 게시가 행을 세우고</strong>, <strong>회차 가리기가 {@code
 * publish_status}를 여닫는다</strong>. 「노출 제어는 구성과 다른 축」이라 미뤄 뒀던 매핑이 여기서 들어오는 것은 그 축을 조작하는 수단이 처음 생겼기
 * 때문이다(FR-14 · SD-10 — 게시 패널과 공개 상태 리스트 두 입구가 같은 값을 짚는다).
 *
 * <p>연관 대신 식별자 스칼라를 드는 것은 노출 구성 4테이블과 같은 이유다 — 어드민은 이 축의 <em>내용</em>을 읽지 않고 걸기만 한다.
 */
@Entity
@Table(name = "episode")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Episode {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "season_id", updatable = false)
  private Long seasonId;

  @Column(name = "anime_id", updatable = false)
  private Long animeId;

  /** 시즌 내 회차 번호 — 전역 오디널이 아니다. */
  @Column(name = "episode_number", updatable = false)
  private Integer episodeNumber;

  /** 작품 통산 회차 번호. 어드민 회차 목록의 정렬 축이자 「회차 번호 직접 입력」이 가리키는 값이다. */
  @Column(name = "absolute_number", updatable = false)
  private Integer absoluteNumber;

  /**
   * 회차 제목 번역 행 포인터. {@code NULL}이면 아직 이 회차의 제목을 아무도 쓰지 않았다는 뜻이다.
   *
   * <p><strong>이 열만 갱신 가능하다.</strong> 회차 메타 교정(FDH-139)이 빈 포인터에 새 번역 행을 붙이는 경로를 열면서 바뀌었다 — 나머지 열은
   * 여전히 회차 축을 만드는 주체(가이드 생성 잡·메타 게시)의 것이라 어드민이 손대지 않는다.
   *
   * <p>{@code UNIQUE}라 두 회차가 한 번역 행을 나눠 갖지 않는다. 그래서 값을 고칠 때 포인터를 옮기지 않고 <strong>가리키는 행의
   * 내용</strong>을 고친다 — 옮기면 남겨진 행이 고아가 되고, 그것은 회수 트리거의 일이 아니라 이 경로의 실수다.
   */
  @Column(name = "title_translation_id")
  private Long titleTranslationId;

  /**
   * 회차 축의 노출 상태 — {@code opened} ⇄ {@code closed}, 두 값뿐이다.
   *
   * <p><strong>다른 열과 달리 갱신 가능하다.</strong> 나머지는 회차 축을 만드는 주체의 것이지만 이 칸은 어드민이 화면에서 직접 여닫는다(FR-14). 작품
   * 축으로 전파하지 않는 것이 계약이다(FR-17 · SD-6) — 한 회차를 가려도 작품은 그대로 공개다.
   *
   * <p>DB {@code CHECK}가 살아 있는 축이라 가드가 두 겹이다(V6). 작품 축은 그 CHECK가 V10에서 제거돼 이 enum 하나가 유일한 가드다 — 같은
   * 값 도메인인데 방어 층이 다르다.
   */
  @Enumerated(EnumType.STRING)
  @Column(name = "publish_status", nullable = false)
  private AnimePublishStatus publishStatus;

  private Episode(
      long seasonId, long animeId, int episodeNumber, int absoluteNumber, long titleTranslationId) {
    this.seasonId = seasonId;
    this.animeId = animeId;
    this.episodeNumber = episodeNumber;
    this.absoluteNumber = absoluteNumber;
    this.titleTranslationId = titleTranslationId;
    this.publishStatus = AnimePublishStatus.opened;
  }

  /**
   * 파이프라인 수집분에서 확인된 회차 하나 — 메타 게시가 세우는 형태다.
   *
   * <p>{@code absoluteNumber}는 파이프라인의 {@code episode_ordinal}을 <strong>그대로</strong> 받는다(D-4). 어드민이
   * 채번하지 않는 이유는 이 번호가 게시본 키의 {@code N}이고 서빙이 그 값으로 GetItem하기 때문이다 — 한 칸이라도 어긋나면 사용자가 다른 회차를 본다.
   *
   * <p>제목 번역 행은 <strong>제목이 하나도 없어도</strong> 함께 세운다. 포인터를 비워 두면 나중에 제목을 채우는 경로가 «행을 만들고 포인터를 건다»는 두
   * 단계가 되고, 그 두 단계가 다른 트랜잭션에 갈리면 아무도 안 가리키는 번역 행이 남는다({@code decisions.md} D-44).
   *
   * <p>노출 상태는 {@code opened}로 시작한다. 실효 노출은 {@code anime ∧ episode}이고 작품 축이 등록 직후 {@code closed}라,
   * 회차를 열어 두어도 사용자에게 새는 것이 없다 — 반대로 {@code closed}로 세우면 작품을 공개한 뒤 회차를 하나씩 열어야 한다.
   *
   * @param titleTranslationId 같은 트랜잭션에서 방금 만든 번역 행의 식별자
   */
  public static Episode of(
      long seasonId, long animeId, int episodeNumber, int absoluteNumber, long titleTranslationId) {
    return new Episode(seasonId, animeId, episodeNumber, absoluteNumber, titleTranslationId);
  }

  /**
   * 제목 번역 행을 붙인다 — 포인터가 비어 있던 회차에만 부른다.
   *
   * <p>부르는 쪽은 같은 트랜잭션에서 방금 만든 번역 행의 식별자를 넘긴다({@code decisions.md} D-44 — 번역 행 INSERT와 이 세팅은 동일
   * 커넥션·동일 트랜잭션이다). 경계가 갈리면 아무도 안 가리키는 번역 행이 남는다.
   */
  public void attachTitle(long titleTranslationId) {
    this.titleTranslationId = titleTranslationId;
  }

  /**
   * 이 회차의 노출을 여닫는다 — <strong>이 행 하나만</strong> 바뀐다.
   *
   * <p>작품 축도 게시본도 건드리지 않는다(FR-17 · US-4.2). 같은 값으로 다시 불러도 결과가 같으므로 화면이 재요청을 막을 필요가 없다.
   */
  public void changeVisibility(AnimePublishStatus publishStatus) {
    this.publishStatus = publishStatus;
  }
}
