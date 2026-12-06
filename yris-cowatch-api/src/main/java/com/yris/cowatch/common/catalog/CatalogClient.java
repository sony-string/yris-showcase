package com.yris.cowatch.common.catalog;

import java.util.Optional;

/**
 * 같이보기 지원 작품 조회 — 동기화 도메인이 구현하고 방 도메인이 방 생성 검증과 스냅샷 조립에 쓴다.
 *
 * <p>조회 실패(DB 장애)는 예외로 올라온다. 구현이 같은 DB를 읽으므로 방 도메인은 따로 대체 동작을 두지 않고 5xx로 둔다.
 */
public interface CatalogClient {

  /**
   * @param cowatchTitleId 같이보기 작품 ID
   * @return 지원 목록에 없으면(어드민이 비공개로 돌렸거나 지웠으면) 빈 값
   */
  Optional<SupportedTitle> findSupportedTitle(long cowatchTitleId);
}
