package com.yris.core.curation.repository;

import com.yris.core.curation.entity.CurationSection;
import com.yris.core.curation.entity.Translation;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 큐레이션 서빙 조회. 쓰기 메서드를 두지 않는다 — 큐레이션의 쓰기 주체는 어드민(크로스 DB 직접)이라 core-api에는 이 테이블들에 INSERT 하는 경로가 아예
 * 없다.
 *
 * <p><strong>이 레포지토리의 핵심은 조인 타입이다.</strong> 작품 게시 조건을 {@code WHERE}가 아니라 {@code Anime} LEFT JOIN의
 * {@code ON} 절에 둔다. {@code WHERE a.publishStatus = 'opened'}로 옮기면 매칭 실패 행의 값이 NULL이라 술어가 거짓이 되어
 * <strong>LEFT JOIN이 INNER JOIN으로 붕괴</strong>하고, 그 순간 항목 0건인 게시 섹션이 응답에서 통째로 증발한다(404로 오인된다). 번역
 * 조인도 같은 이유로 전부 LEFT다 — INNER면 부제·추천 이유가 미저작인 정상 행이 전량 소거된다.
 *
 * <p><strong>두 축의 게시 표현이 갈린다.</strong> 섹션은 <strong>{@code CurationPublished}에 행이 있는가</strong>이고,
 * 작품은 {@code publishStatus} <strong>컬럼 값</strong>({@code opened|closed})이다. 그래서 섹션 쪽은 조인이 판정을 지고 작품
 * 쪽은 화이트리스트 술어가 진다. 작품 쪽 판정은 언제나 화이트리스트(가시 상태 열거)이지 블랙리스트가 아니다 — 새 상태가 늘 때 조용히 뚫리지 않게.
 *
 * <p><strong>조인이 전부 명시 조인({@code JOIN &lt;Entity&gt; alias ON ...})인 이유</strong>: 엔티티에 연관 매핑이 없다.
 * 번역 포인터는 스칼라 {@code Long}이고({@link Translation}), 게시 행도 섹션으로 나가는 연관을 갖지 않는다 — 연관을 두면
 * cascade·orphanRemoval이 번역 회수 트리거와 삭제 주체를 다투기 때문이다. 그 대가로 조인 조건을 손으로 쓰지만, 조인 타입을 이 파일에서 눈으로 확인할 수
 * 있다는 이득이 그보다 크다(위 문단이 지키려는 것이 정확히 그 조인 타입이다).
 */
public interface CurationSectionRepository extends Repository<CurationSection, Long> {

  /**
   * 게시 섹션 메타 목록 — 카드는 조인하지 않는다(부트스트랩은 메타만 나른다).
   *
   * <p><strong>드라이빙이 {@code CurationPublished}다.</strong> 그래서 게시 조건절이 <strong>없다</strong> — 이 테이블에
   * 있는 행이 곧 게시분이라 {@code WHERE}에 쓸 조건 자체가 소멸했다. 필터와 정렬 키가 한 테이블에 모여 "게시된 것들을 순서대로"가 쿼리 형태로 드러난다.
   * 드라이빙을 {@code CurationSection}으로 되돌리면 게시 판정을 다시 술어로 써야 하고, 그 술어를 빠뜨리는 실수가 되살아난다.
   *
   * <p>{@code itemCount}는 실제 카드와 <strong>같은 화이트리스트</strong>로 센다({@link
   * GuideSectionRow#getItemCount}). {@code count}가 {@code Long}이라 프로젝션 타입({@code Integer})에 맞춰
   * 명시적으로 좁힌다.
   *
   * @param lang 요청 언어({@code en|ko}) — 웹 경계에서 이미 검증된 값이다.
   */
  @Query(
      """
      SELECT s.id AS sectionId,
             s.slug AS slug,
             CASE WHEN :lang = 'ko' THEN sectionTitle.koText
                  ELSE sectionTitle.enText END AS title,
             CASE WHEN :lang = 'ko' THEN sectionSubtitle.koText
                  ELSE sectionSubtitle.enText END AS sectionSubtitle,
             cp.displayOrder AS displayOrder,
             CAST((SELECT count(i)
                     FROM CurationItem i
                     JOIN Anime a ON a.id = i.animeId
                    WHERE i.sectionId = s.id
                      AND a.publishStatus = AnimePublishStatus.opened) AS Integer) AS itemCount
        FROM CurationPublished cp
        JOIN CurationSection s
          ON s.id = cp.sectionId
        LEFT JOIN Translation sectionTitle
               ON sectionTitle.id = s.titleTranslationId
        LEFT JOIN Translation sectionSubtitle
               ON sectionSubtitle.id = s.sectionSubtitleTranslationId
       ORDER BY cp.displayOrder
      """)
  List<GuideSectionRow> findPublishedSectionMeta(@Param("lang") String lang);

  /**
   * 한 섹션의 카드 목록.
   *
   * <p>여기서는 드라이빙이 <strong>{@code CurationSection}이다</strong> — 부트스트랩과 다르다. 조회 키가 {@code slug}이고 그
   * 필드가 이 엔티티에 있기 때문이다. 게시 판정은 {@code CurationPublished} <strong>INNER JOIN</strong>이 지고, 이 쿼리는 그쪽의
   * {@code displayOrder}를 읽지 않는다(항목 순서는 {@code CurationItem}이 소유한다).
   *
   * <p>{@code CurationPublished} 조인만 INNER인 것은 위 LEFT 규약의 예외가 아니라 <strong>적용 대상이 아니다</strong>.
   * LEFT가 지키려는 것은 <em>자식 행이 없다고 부모가 증발하지 않는 것</em>인데, 게시 행은 자식이 아니라 드라이빙 행 자체의 게시 자격이다 — 매칭 실패는 곧
   * "이 섹션은 미게시"이고 응답에서 빠지는 것이 정답이다.
   *
   * <p>그 조인을 통과하면 아래가 전부 LEFT라 <strong>게시 섹션이 존재하면 최소 1행</strong>이 나온다. 그래서 결과가 비었다는 것은 곧 "그 slug의
   * 게시 섹션이 없다"는 뜻이고, 404 판정에 별도 존재 확인 쿼리가 필요 없다.
   *
   * @param slug 섹션의 안정 URL 식별자
   * @param lang 요청 언어({@code en|ko})
   */
  @Query(
      """
      SELECT a.id AS animeId,
             CASE WHEN :lang = 'ko' THEN animeTitle.koText
                  ELSE animeTitle.enText END AS title,
             a.coverAssetKey AS coverAssetKey,
             a.genreCode AS genreCode,
             a.totalEpisodes AS totalEpisodes,
             CASE WHEN :lang = 'ko' THEN reason.koText
                  ELSE reason.enText END AS recommendationReason
        FROM CurationSection s
        JOIN CurationPublished cp
          ON cp.sectionId = s.id
        LEFT JOIN CurationItem i
               ON i.sectionId = s.id
        LEFT JOIN Anime a
               ON a.id = i.animeId
              AND a.publishStatus = AnimePublishStatus.opened
        LEFT JOIN Translation animeTitle
               ON animeTitle.id = a.titleTranslationId
        LEFT JOIN Translation reason
               ON reason.id = i.recommendationReasonTranslationId
       WHERE s.slug = :slug
       ORDER BY i.displayOrder
      """)
  List<CurationItemRow> findPublishedItems(@Param("slug") String slug, @Param("lang") String lang);
}
