package com.yris.admin.activity.service;

import com.yris.admin.activity.dto.interdomain.query.RevealActivityQuery;
import com.yris.admin.activity.dto.interdomain.result.RevealActivityPageResult;
import com.yris.admin.activity.exception.ActivityException;
import com.yris.admin.crossdb.guidegen.repository.NameRevealChangeViewRepository;
import com.yris.admin.crossdb.guidegen.repository.NameRevealChangeViewRepository.ChangeRow;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 활동 기록의 공개 회차 변경 — 작품 확인 → 쪽 → 수를 읽기 전용 트랜잭션 하나에서 읽는다.
 *
 * <p>트랜잭션 경계를 애노테이션이 아니라 {@link TransactionTemplate}으로 여는 근거는 {@link ActivityContractGateway}와 같다 —
 * 연결 실패를 이 클래스가 잡아 {@code upstream-unavailable}로 접는다.
 *
 * <p>거름이 없다. 저장·되돌리기·고정 풀림이 한 목록에 시각순으로 섞이고, 고정 풀림의 행위자는 {@code pipeline}이다.
 */
@Service
public class RevealActivityReader {

  private final OnboardingRegistrationViewRepository registrationViewRepository;
  private final NameRevealChangeViewRepository nameRevealChangeViewRepository;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate readOnlyTransaction;

  public RevealActivityReader(
      OnboardingRegistrationViewRepository registrationViewRepository,
      NameRevealChangeViewRepository nameRevealChangeViewRepository,
      ObjectMapper objectMapper,
      @Qualifier("guideGenTransactionManager")
          PlatformTransactionManager guideGenTransactionManager) {
    this.registrationViewRepository = registrationViewRepository;
    this.nameRevealChangeViewRepository = nameRevealChangeViewRepository;
    this.objectMapper = objectMapper;
    this.readOnlyTransaction = new TransactionTemplate(guideGenTransactionManager);
    this.readOnlyTransaction.setReadOnly(true);
  }

  /**
   * 한 쪽 — 범위 밖 쪽은 빈 목록과 전체 수다.
   *
   * @throws ActivityException 쪽 번호 위반은 {@code invalid-request}, 작품 부재는 {@code not-found}, 계약 장애는
   *     {@code upstream-unavailable}
   */
  public RevealActivityPageResult reveals(RevealActivityQuery query) {
    long animeId = ActivityQueryValidator.animeId(query.animeId());
    int page = ActivityQueryValidator.page(query.page());
    int size = ActivityQueryValidator.PAGE_SIZE;

    Page<ChangeRow> found;
    try {
      found = readOnlyTransaction.execute(status -> read(animeId, page, size));
    } catch (DataAccessException | TransactionException exception) {
      throw ActivityException.upstreamUnavailable(rootMessage(exception));
    }
    return new RevealActivityPageResult(
        found.getContent().stream().map(this::toRow).toList(),
        page,
        size,
        found.getTotalElements());
  }

  /**
   * 트랜잭션 안의 본문 — 쪽 번호는 사람이 보는 1부터, 데이터 접근 계층은 0부터 센다. 오프셋이 int를 넘는 쪽은 쪽 조회 없이 전체 수만 읽는다(반드시 범위
   * 밖이다).
   */
  private Page<ChangeRow> read(long animeId, int page, int size) {
    if (!registrationViewRepository.existsById(animeId)) {
      throw ActivityException.notFound(
          "anime %d is not on the registration surface".formatted(animeId));
    }
    if (ActivityQueryValidator.offsetOverflows(page, size)) {
      return new PageImpl<>(
          List.of(), PageRequest.of(0, size), nameRevealChangeViewRepository.countChanges(animeId));
    }
    return nameRevealChangeViewRepository.findChangePage(animeId, PageRequest.of(page - 1, size));
  }

  private RevealActivityPageResult.Row toRow(ChangeRow row) {
    return new RevealActivityPageResult.Row(
        row.getChangeId(),
        row.getNameKey(),
        row.getGroupKey(),
        row.getKind(),
        row.getSurface(),
        row.getChangeKind(),
        row.getBeforeRevealStart(),
        row.getAfterRevealStart(),
        row.getBeforeBasis(),
        row.getAfterBasis(),
        strings(row.getAddedSurfaces()),
        row.getActorName(),
        row.getReason(),
        row.getJobId(),
        row.getCreatedAt());
  }

  /** JSON 문자열 배열 원문 → 목록. */
  private List<String> strings(String json) {
    List<String> values = new ArrayList<>();
    if (json == null) {
      return values;
    }
    for (JsonNode element : objectMapper.readTree(json)) {
      values.add(element.asString());
    }
    return values;
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }
}
