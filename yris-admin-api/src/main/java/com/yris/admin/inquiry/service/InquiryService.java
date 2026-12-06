package com.yris.admin.inquiry.service;

import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.crossdb.core.repository.InquiryCategoryRepository;
import com.yris.admin.crossdb.core.repository.InquiryRepository;
import com.yris.admin.crossdb.core.repository.InquiryRepository.InquiryRow;
import com.yris.admin.inquiry.dto.interdomain.command.ChangeInquiryStatusCommand;
import com.yris.admin.inquiry.dto.interdomain.query.InquiryDetailQuery;
import com.yris.admin.inquiry.dto.interdomain.query.InquiryPageQuery;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryCategoryListResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryDetailResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryItemResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryPageResult;
import com.yris.admin.inquiry.exception.InquiryException;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 어드민의 문의 처리 — 목록·상세 조회와 상태 전환.
 *
 * <p>조회는 {@code yris_core} 읽기 전용 트랜잭션 하나로 끝낸다. 목록 한 줄이 다섯 표에 걸쳐 있어 조인 한 벌로 읽고, 표시 제목·제출자 표시처럼
 * <b>저장하지 않는 값</b>만 여기서 만든다.
 *
 * <p>쓰기는 {@link InquiryRecordWriter}가 진다 — 잠금과 판정이 한 경계에 있어야 해서 경계를 좁게 뗐다. 전환 뒤 상세를 다시 읽어 돌려주는 것은
 * 화면이 그 응답으로 처리 패널을 바로 갱신하기 때문이다.
 */
@Service
public class InquiryService {

  private static final String SUBMITTER_MEMBER = "member";
  private static final String SUBMITTER_VISITOR = "visitor";

  /** 비회원 이메일 표시 상태 — 값이 있음·파기됨·미입력. */
  private static final String EMAIL_PRESENT = "present";

  private static final String EMAIL_PURGED = "purged";
  private static final String EMAIL_NOT_PROVIDED = "not-provided";

  private final InquiryRepository inquiryRepository;
  private final InquiryCategoryRepository categoryRepository;
  private final InquiryRecordWriter recordWriter;
  private final Clock clock;
  private final Period visitorEmailRetention;

  /**
   * @param visitorEmailRetention 비회원 회신 이메일 보관 기간 — <b>접수 서버의 파기 잡과 같은 값</b>이어야 한다. 어긋나면 이미 파기된 주소를
   *     「미입력」으로, 아직 남은 주소를 「파기됨」으로 표시한다
   */
  public InquiryService(
      InquiryRepository inquiryRepository,
      InquiryCategoryRepository categoryRepository,
      InquiryRecordWriter recordWriter,
      Clock clock,
      @Value("${yris.inquiry.visitor-email-retention:P3Y}") Period visitorEmailRetention) {
    this.inquiryRepository = inquiryRepository;
    this.categoryRepository = categoryRepository;
    this.recordWriter = recordWriter;
    this.clock = clock;
    this.visitorEmailRetention = visitorEmailRetention;
  }

  /** 카테고리 전체 — 숨긴 것까지. 목록 필터의 선택지라 사용자 쪽 목록과 달리 빼지 않는다. */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public InquiryCategoryListResult categories() {
    return new InquiryCategoryListResult(
        categoryRepository.findAllRows().stream()
            .map(
                row ->
                    new InquiryCategoryListResult.Category(
                        row.getSlug(),
                        labelOf(row.getLabelKo(), row.getSlug()),
                        row.getHidden(),
                        row.getDisplayOrder()))
            .toList());
  }

  /** 목록 한 페이지 — 범위 밖 페이지는 거절이 아니라 빈 목록과 실제 전체 건수다. */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public InquiryPageResult page(InquiryPageQuery query) {
    Set<String> knownSlugs =
        categoryRepository.findAllRows().stream()
            .map(InquiryCategoryRepository.CategoryRow::getSlug)
            .collect(Collectors.toSet());
    String category = InquiryQueryValidator.category(query.category(), knownSlugs);
    InquiryStatus status = InquiryQueryValidator.statusFilter(query.status());
    UUID submitterUid = InquiryQueryValidator.submitterUid(query.submitterUid());
    int page = InquiryQueryValidator.page(query.page());
    int size = InquiryQueryValidator.size(query.size());

    Page<InquiryRow> found =
        inquiryRepository.findRows(category, status, submitterUid, PageRequest.of(page - 1, size));
    return new InquiryPageResult(
        found.getContent().stream().map(this::toItem).toList(),
        page,
        size,
        found.getTotalElements());
  }

  /** 상세 — 목록 한 줄에 본문과 처리 기록을 더한다. */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public InquiryDetailResult detail(InquiryDetailQuery query) {
    InquiryRow row =
        inquiryRepository
            .findRow(query.inquiryId())
            .orElseThrow(
                () ->
                    InquiryException.notFound(
                        "inquiry not found: %d".formatted(query.inquiryId())));
    return toDetail(row);
  }

  /**
   * 상태 전환 — 검증은 여기서, 잠금·판정·쓰기는 기록기에서, 응답은 다시 읽은 상세다.
   *
   * @throws InquiryException 본문 위반은 400, 문의 부재는 404, 허용되지 않는 전환은 409
   */
  public InquiryDetailResult changeStatus(ChangeInquiryStatusCommand command) {
    InquiryStatus requested = InquiryQueryValidator.requestedStatus(command.status());
    String note = InquiryQueryValidator.note(command.note(), requested);

    recordWriter.transition(command.inquiryId(), requested, note, command.actorName());
    return detail(new InquiryDetailQuery(command.inquiryId()));
  }

  private InquiryDetailResult toDetail(InquiryRow row) {
    return new InquiryDetailResult(
        toItem(row),
        row.getTitle(),
        row.getContent(),
        row.getRequestedAnimeTitle(),
        row.getInProgressAt(),
        row.getClosingNote(),
        row.getUpdatedAt());
  }

  private InquiryItemResult toItem(InquiryRow row) {
    return new InquiryItemResult(
        row.getInquiryId(),
        row.getCategorySlug(),
        labelOf(row.getCategoryLabelKo(), row.getCategorySlug()),
        row.getStatus().code(),
        InquiryDisplayTitle.of(row.getTitle(), row.getRequestedAnimeTitle(), row.getContent()),
        submitterOf(row),
        row.getAssigneeAdminId(),
        reportOf(row),
        row.getCreatedAt(),
        row.getClosedAt());
  }

  /**
   * 제출자 표시 — 회원은 이메일 행과 계정이 살아 있을 때만 값을 싣는다.
   *
   * <p>탈퇴 대기(계정 soft-delete)와 계정 파기(연결 끊김)를 같은 모습으로 두는 것은 의도다. 둘 다 그 사람의 정보를 더는 보여 주지 않기로 한 상태이고,
   * 화면이 구분해 안내할 다음 행동도 없다.
   */
  private InquiryItemResult.Submitter submitterOf(InquiryRow row) {
    if (SUBMITTER_MEMBER.equals(row.getSubmitterType())) {
      boolean linked = row.getSubmitterUid() != null && row.getSubmitterDeletedAt() == null;
      return new InquiryItemResult.Submitter(
          SUBMITTER_MEMBER,
          linked ? row.getSubmitterUid().toString() : null,
          linked ? row.getSubmitterName() : null,
          linked ? row.getMemberEmail() : null,
          linked ? row.getMemberEmailVerified() : null,
          null);
    }
    String email = row.getVisitorEmail();
    return new InquiryItemResult.Submitter(
        SUBMITTER_VISITOR, null, null, email, null, visitorEmailStatus(row, email));
  }

  /**
   * 비회원 이메일의 상태 — 행이 없을 때 「파기됨」과 「미입력」을 가른다.
   *
   * <p>가르는 기준은 접수 시각뿐이다. 파기 잡이 지운 뒤와 애초에 입력하지 않은 경우가 DB 에서 같은 모습(행 없음)이라, 보관 기간이 지났으면 파기된 것으로 본다 —
   * 3년 지난 기타 문의 중 원래 입력하지 않은 것도 「파기됨」으로 보이는 오차는 수용한다.
   */
  private String visitorEmailStatus(InquiryRow row, String email) {
    if (email != null) {
      return EMAIL_PRESENT;
    }
    Instant threshold =
        clock.instant().atZone(ZoneOffset.UTC).minus(visitorEmailRetention).toInstant();
    return row.getCreatedAt().isBefore(threshold) ? EMAIL_PURGED : EMAIL_NOT_PROVIDED;
  }

  /** 신고 맥락 — 신고가 아니면 통째로 없다. */
  private InquiryItemResult.Report reportOf(InquiryRow row) {
    if (row.getReportType() == null) {
      return null;
    }
    return new InquiryItemResult.Report(
        row.getReportAnimeId(),
        row.getReportSeasonNumber(),
        row.getReportEpisodeNumber(),
        row.getReportAnimeTitleKo(),
        row.getBlockType(),
        row.getReportType(),
        row.getReportLang());
  }

  /** 라벨이 미저작이면 slug 로 대신한다 — 빈 칸을 내리면 화면이 아무것도 못 그린다. */
  private static String labelOf(String labelKo, String slug) {
    return labelKo == null ? slug : labelKo;
  }
}
