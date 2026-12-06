package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingViewId;
import java.util.List;
import org.springframework.data.repository.Repository;

/**
 * 자막 매핑 뷰 조회. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>차단 배너가 묻는 것은 건수 하나라 행을 들어 자바에서 세지 않는다 — 자막이 많은 작품에서 파일 수백 건이 그대로 힙에 올라온다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조.
 */
public interface SubtitleMappingViewRepository
    extends Repository<SubtitleMappingView, SubtitleMappingViewId> {

  /**
   * 매핑 갈래별 건수.
   *
   * @param animeId 대상 작품
   * @param mappingState 셀 갈래. 차단 신호는 미해소 갈래({@link ContractViewSql#SUBTITLE_MAPPING_UNRESOLVED})만
   *     센다
   */
  long countByAnimeIdAndMappingState(long animeId, String mappingState);

  /** 한 작품의 매핑 행 전량 — 매핑이 실제로 서는지 확인하는 진입점이다. */
  List<SubtitleMappingView> findByAnimeId(long animeId);

  /**
   * 한 작품의 매핑 행 전량 — 소스·엔트리·파일 오름차순.
   *
   * <p>정렬을 호출부가 명시한다(「호출부 정렬」 규율). 뷰에 시각 컬럼이 없어 정렬 축은 이 둘뿐이고, 자막 매핑 탭의 대표 파일 선정(같은 유래끼리 엔트리·파일 첫
   * 행)이 이 순서 위에 선다.
   */
  List<SubtitleMappingView> findByAnimeIdOrderBySourceAscEntryAscFileAsc(long animeId);
}
