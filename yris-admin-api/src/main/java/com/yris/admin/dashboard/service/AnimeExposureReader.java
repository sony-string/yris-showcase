package com.yris.admin.dashboard.service;

import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품이 사용자 화면에 공개돼 있는가, 커버가 무엇인가 — <strong>서빙 쪽 작품 축</strong>에서 읽는다.
 *
 * <p>이 두 사실은 파이프라인 계약 뷰에 없다. 노출 제어는 생성이 아니라 서빙의 일이라 작품 축 컬럼으로 살고, 두 논리 DB를 한 쿼리로 볼 수는 없으므로 검색은 두
 * 조회를 합쳐 한 응답을 만든다.
 *
 * <p>트랜잭션 매니저 이름을 명시한다 — 생략하면 어드민 자기 DB 경계에 붙는다.
 */
@Service
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class AnimeExposureReader {

  private final AnimeRepository animeRepository;

  public AnimeExposureReader(AnimeRepository animeRepository) {
    this.animeRepository = animeRepository;
  }

  /**
   * 주어진 작품들의 공개 여부와 커버 키.
   *
   * <p><strong>없는 작품은 결과에 없다 — 호출자는 «공개 아님·커버 없음»으로 접는다.</strong> 등록 설정만 남고 작품 행이 사라진 상태는 정상 경로에서
   * 나오지 않지만, 그때 화면이 그 작품을 공개된 것으로 그리면 있지도 않은 노출을 사람이 확인하러 가게 된다.
   *
   * <p>빈 집합이면 아예 묻지 않는다 — 원소 없는 목록 조건은 데이터베이스마다 다루는 방식이 갈리는 자리다.
   */
  public Map<Long, Exposure> exposures(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, Exposure> exposures = new HashMap<>();
    for (AnimeRepository.ExposureRow row : animeRepository.findExposuresByIds(animeIds)) {
      exposures.put(
          row.getAnimeId(),
          new Exposure(
              row.getPublishStatus() == AnimePublishStatus.opened, row.getCoverAssetKey()));
    }
    return Map.copyOf(exposures);
  }

  /**
   * 작품 한 개의 노출 재료.
   *
   * @param opened 사용자 화면에 공개돼 있는가
   * @param coverAssetKey 커버 저장 키. 없으면 {@code null}
   */
  public record Exposure(boolean opened, String coverAssetKey) {}
}
