package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.query.AnimeManageListQuery;
import com.yris.admin.anime.dto.interdomain.result.AnimeManagePageResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.guidegen.repository.RegisteredAnimeViewRepository.ManageFactsRow;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작품 관리 목록 — 작품 레코드 기본키로 커서를 자르고, 자른 식별자로만 등록 쪽 사실을 붙인다(SPEC-FDH-135-list-api §2 · ARCH-FDH-135 §6
 * D-8).
 *
 * <p>모수가 작품 레코드라 등록 설정이 실리지 않은 작품(미완성 등록)도 목록에 나온다(SD-1). 두 논리 DB를 각자의 트랜잭션으로 읽고, 그 사이의 변동은 다음 묶음에서
 * 맞춰진다.
 */
@Service
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class AnimeManageListService {

  static final String REGISTRATION_MISSING = "registration_missing";
  static final String WIKI_ENTRYPOINT_MISSING = "wiki_entrypoint_missing";
  static final String BLOCK_SELECTION_EMPTY = "block_selection_empty";

  private static final int DEFAULT_SIZE = 20;
  private static final int MAX_SIZE = 50;
  private static final int MAX_QUERY_LENGTH = 100;

  private final AnimeRepository animeRepository;
  private final AnimeManageViewReader animeManageViewReader;

  public AnimeManageListService(
      AnimeRepository animeRepository, AnimeManageViewReader animeManageViewReader) {
    this.animeRepository = animeRepository;
    this.animeManageViewReader = animeManageViewReader;
  }

  /**
   * 한 묶음 — {@code size + 1}개를 읽어 다음 묶음 유무를 건수 없이 판정한다.
   *
   * @throws AnimeException 파라미터 위반이면 {@code invalid-query}
   */
  public AnimeManagePageResult page(AnimeManageListQuery query) {
    long cursor = parseCursor(query.cursor());
    int size = parseSize(query.size());
    String text = parseText(query.query());

    List<Long> pageIds;
    Long nextCursor;
    if (text == null) {
      List<Long> ids = animeRepository.findIdsBelow(cursor, Limit.of(size + 1));
      pageIds = ids.size() > size ? ids.subList(0, size) : ids;
      nextCursor = ids.size() > size ? pageIds.getLast() : null;
    } else {
      SearchPage found = searchPage(text, cursor, size);
      pageIds = found.ids();
      nextCursor = found.nextCursor();
    }

    Map<Long, ManageFactsRow> facts = animeManageViewReader.facts(pageIds);
    return new AnimeManagePageResult(
        pageIds.stream().map(id -> toItem(id, facts.get(id))).toList(), nextCursor);
  }

  /**
   * 검색 한 묶음 — 커서 아래 제목 일치를 {@code size + 1}개만 읽어 core에서 실재하는 것만 남긴다(SPEC-FDH-135-list-api §2).
   *
   * <p>제목 후보가 꽉 찼으면(맞는 작품이 더 있다) 그 마지막 식별자가 <strong>경계</strong>다. 경계 아래에는 아직 읽지 않은 제목 일치가 있을 수 있어,
   * 그보다 작은 후보(식별자 일치, 또는 core에 없어 빠진 자리 뒤의 것)를 이번 묶음에 넣으면 다음 커서가 그 사이를 건너뛴다.
   */
  private SearchPage searchPage(String text, long cursor, int size) {
    List<Long> titleIds = animeManageViewReader.titleMatches(text, cursor, size + 1);
    long floor = titleIds.size() > size ? titleIds.getLast() : 0;
    Set<Long> candidates = new HashSet<>(titleIds);
    identifierOf(text).filter(id -> id < cursor && id >= floor).ifPresent(candidates::add);
    List<Long> ids =
        candidates.isEmpty()
            ? List.of()
            : animeRepository.findIdsBelowAmong(cursor, candidates, Limit.of(size + 1));
    List<Long> pageIds = ids.size() > size ? ids.subList(0, size) : ids;
    if (ids.size() <= size && floor == 0) {
      return new SearchPage(pageIds, null);
    }
    return new SearchPage(pageIds, pageIds.isEmpty() ? floor : pageIds.getLast());
  }

  private record SearchPage(List<Long> ids, Long nextCursor) {}

  private static AnimeManagePageResult.Item toItem(long animeId, ManageFactsRow facts) {
    if (facts == null) {
      return new AnimeManagePageResult.Item(
          animeId, String.valueOf(animeId), List.of(REGISTRATION_MISSING), false);
    }
    List<String> reasons = new ArrayList<>(2);
    if (facts.getWikiEntrypointMissing()) {
      reasons.add(WIKI_ENTRYPOINT_MISSING);
    }
    if (facts.getBlockSelectionEmpty()) {
      reasons.add(BLOCK_SELECTION_EMPTY);
    }
    return new AnimeManagePageResult.Item(
        animeId, facts.getDisplayTitle(), reasons, facts.getWithdrawn());
  }

  /** 커서가 없으면 모든 식별자보다 큰 경계다. */
  private static long parseCursor(String raw) {
    if (raw == null) {
      return Long.MAX_VALUE;
    }
    Long cursor = parseLong(raw);
    if (cursor == null || cursor <= 0) {
      throw AnimeException.invalidQuery("cursor must be a positive integer");
    }
    return cursor;
  }

  private static int parseSize(String raw) {
    if (raw == null) {
      return DEFAULT_SIZE;
    }
    Long size = parseLong(raw);
    if (size == null || size < 1 || size > MAX_SIZE) {
      throw AnimeException.invalidQuery("size must be an integer between 1 and " + MAX_SIZE);
    }
    return size.intValue();
  }

  /** 생략은 «검색 없음»({@code null})이고, 보냈는데 비었으면 위반이다. */
  private static String parseText(String raw) {
    if (raw == null) {
      return null;
    }
    String text = raw.strip();
    if (text.isEmpty() || text.length() > MAX_QUERY_LENGTH) {
      throw AnimeException.invalidQuery(
          "query must be 1 to " + MAX_QUERY_LENGTH + " characters after trimming");
    }
    return text;
  }

  /** 검색어 전체가 양의 정수면 그 식별자도 맞는 작품이다. 범위를 넘는 숫자는 제목으로만 찾는다. */
  private static Optional<Long> identifierOf(String text) {
    Long id = text.chars().allMatch(Character::isDigit) ? parseLong(text) : null;
    return id != null && id > 0 ? Optional.of(id) : Optional.empty();
  }

  private static Long parseLong(String raw) {
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException exception) {
      return null;
    }
  }
}
