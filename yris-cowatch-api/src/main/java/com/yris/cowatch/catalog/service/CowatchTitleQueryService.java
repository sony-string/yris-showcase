package com.yris.cowatch.catalog.service;

import com.yris.cowatch.catalog.dto.interdomain.query.CowatchTitleSearchQuery;
import com.yris.cowatch.catalog.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.cowatch.catalog.repository.CatalogQueryRepository;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 REST 두 개의 조회 — 모든 프로파일에서 뜬다.
 *
 * <p>상세는 방·싱크와 같은 {@link CatalogClient}를 거친다. REST와 서버 안 조회가 한 정의를 봐야 웹 폼·확장·방 검증이 같은 작품을 같은 값으로
 * 본다. 그래서 {@code stub}에서는 상세도 가짜를 따른다. 상세의 트랜잭션은 실제 구현이 연다 — 여기서 열면 가짜를 부를 때도 DB 연결을 잡는다.
 */
@Service
public class CowatchTitleQueryService {

  private final CatalogClient catalogClient;
  private final CatalogQueryRepository repository;
  private final AssetUrlFactory assets;

  public CowatchTitleQueryService(
      CatalogClient catalogClient, CatalogQueryRepository repository, AssetUrlFactory assets) {
    this.catalogClient = catalogClient;
    this.repository = repository;
    this.assets = assets;
  }

  /**
   * 공개 작품 한 쪽과 전체 수 — 두 문장이 읽기 전용 트랜잭션 하나에 든다.
   *
   * @param query 검색어와 쪽 번호
   */
  @Transactional(readOnly = true)
  public CowatchTitlePageResult search(CowatchTitleSearchQuery query) {
    long offset = (query.page() - 1L) * CatalogQueryRepository.PAGE_SIZE;
    var items =
        repository.searchPublished(query.query(), offset).stream()
            .map(
                row ->
                    new CowatchTitlePageResult.Item(
                        row.id(),
                        row.animeId(),
                        CatalogTitleNames.of(row.titleKo(), row.titleEn()),
                        assets.absoluteUrl(row.coverAssetKey())))
            .toList();
    long total = repository.countPublished(query.query());
    return new CowatchTitlePageResult(items, query.page(), CatalogQueryRepository.PAGE_SIZE, total);
  }

  /**
   * 공개 작품 하나.
   *
   * @param cowatchTitleId 같이보기 작품 ID
   * @throws CowatchTitleNotFoundException 없거나 비공개거나 지운 작품이면
   */
  public SupportedTitle detail(long cowatchTitleId) {
    return catalogClient
        .findSupportedTitle(cowatchTitleId)
        .orElseThrow(CowatchTitleNotFoundException::new);
  }
}
