package com.yris.admin.anime.service;

import com.yris.admin.crossdb.guidegen.repository.RegisteredAnimeViewRepository;
import com.yris.admin.crossdb.guidegen.repository.RegisteredAnimeViewRepository.ManageFactsRow;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 관리 목록의 파이프라인 쪽 절반 — 등록 재료·표시명과 제목 검색(ARCH-FDH-135 §6 D-8).
 *
 * <p>작품 레코드를 자르는 core 조회와 트랜잭션 매니저가 달라 클래스를 나눈다. 이름을 생략하면 어드민 자기 DB 경계에 붙는다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class AnimeManageViewReader {

  /** {@code LIKE}에서 뜻을 갖는 문자 — 리터럴로 만들려면 이스케이프 문자를 앞에 붙여야 한다. */
  private static final String LIKE_ESCAPE = "\\";

  private final RegisteredAnimeViewRepository registeredAnimeViewRepository;

  public AnimeManageViewReader(RegisteredAnimeViewRepository registeredAnimeViewRepository) {
    this.registeredAnimeViewRepository = registeredAnimeViewRepository;
  }

  /** 식별자 묶음의 등록 쪽 사실. 등록 설정이 없는 작품은 결과에 없다. */
  public Map<Long, ManageFactsRow> facts(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, ManageFactsRow> facts = new HashMap<>();
    for (ManageFactsRow row : registeredAnimeViewRepository.findManageFacts(animeIds)) {
      facts.put(row.getAnimeId(), row);
    }
    return facts;
  }

  /**
   * 커서 아래에서 제목 네 축 중 하나라도 부분일치하는 작품 식별자 — 내림차순 {@code limit}개까지. 와일드카드 문자는 리터럴로 찾는다.
   *
   * @param text 트림을 마친 검색어
   */
  public List<Long> titleMatches(String text, long cursor, int limit) {
    String escaped =
        text.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
            .replace("%", LIKE_ESCAPE + "%")
            .replace("_", LIKE_ESCAPE + "_");
    return registeredAnimeViewRepository.findAnimeIdsByTitle(
        "%" + escaped.toLowerCase(Locale.ROOT) + "%", cursor, limit);
  }
}
