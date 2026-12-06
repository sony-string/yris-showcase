package com.yris.admin.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.crossdb.core.repository.InquiryCategoryRepository;
import com.yris.admin.crossdb.core.repository.InquiryRepository;
import com.yris.admin.crossdb.core.repository.InquiryRepository.InquiryRow;
import com.yris.admin.inquiry.dto.interdomain.query.InquiryDetailQuery;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryDetailResult;
import com.yris.admin.inquiry.dto.interdomain.result.InquiryItemResult;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 표시 판정 — 행이 없을 때 「파기됨」과 「미입력」을 가르는 기준, 그리고 회원 정보를 언제 비우는가.
 *
 * <p>이 둘은 DB 에서 <strong>같은 모습</strong>(행 없음·연결 없음)이라 조회로는 구분되지 않는다. 가르는 것은 접수 시각과 계정 상태이고, 그 판정을 이
 * 계층에서 고정한다.
 */
@ExtendWith(MockitoExtension.class)
class InquiryServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
  private static final long INQUIRY_ID = 7L;

  @Mock private InquiryRepository inquiryRepository;
  @Mock private InquiryCategoryRepository categoryRepository;
  @Mock private InquiryRecordWriter recordWriter;

  @Nested
  @DisplayName("비회원 이메일 상태")
  class VisitorEmailStatus {

    @Test
    @DisplayName("행이 있으면 present다")
    void reportsPresent() {
      givenRow(visitorRow("visitor@example.com", minus(Period.ofDays(1))));

      assertThat(submitter().emailStatus()).isEqualTo("present");
      assertThat(submitter().email()).isEqualTo("visitor@example.com");
    }

    @Test
    @DisplayName("행이 없고 보관 기간 안이면 미입력이다")
    void reportsNotProvided() {
      givenRow(visitorRow(null, minus(Period.ofDays(365))));

      assertThat(submitter().emailStatus()).isEqualTo("not-provided");
    }

    @Test
    @DisplayName("행이 없고 보관 기간이 지났으면 파기된 것으로 본다")
    void reportsPurged() {
      // 파기 잡이 지운 뒤와 애초에 입력하지 않은 경우가 DB 에서 같은 모습이라 시각으로 가른다.
      givenRow(visitorRow(null, minus(Period.ofYears(3).plusDays(1))));

      assertThat(submitter().emailStatus()).isEqualTo("purged");
    }
  }

  @Nested
  @DisplayName("회원 표시")
  class MemberDisplay {

    @Test
    @DisplayName("활성 계정이면 uid·이름·접수 당시 이메일을 싣는다")
    void showsActiveMember() {
      UUID uid = UUID.randomUUID();
      givenRow(memberRow(uid, "김영표", "yp@example.com", true, null));

      InquiryItemResult.Submitter submitter = submitter();
      assertThat(submitter)
          .extracting(
              InquiryItemResult.Submitter::type,
              InquiryItemResult.Submitter::uid,
              InquiryItemResult.Submitter::name,
              InquiryItemResult.Submitter::email,
              InquiryItemResult.Submitter::emailVerified,
              InquiryItemResult.Submitter::emailStatus)
          .containsExactly("member", uid.toString(), "김영표", "yp@example.com", true, null);
    }

    @Test
    @DisplayName("탈퇴 대기 계정이면 제출자 정보를 싣지 않는다")
    void hidesWithdrawnMember() {
      givenRow(memberRow(UUID.randomUUID(), "김영표", "yp@example.com", true, NOW));

      assertThat(submitter().uid()).isNull();
      assertThat(submitter().name()).isNull();
      assertThat(submitter().email()).isNull();
      assertThat(submitter().emailVerified()).isNull();
    }

    @Test
    @DisplayName("연결이 끊긴 회원 문의도 같은 모습이다")
    void hidesUnlinkedMember() {
      // 계정 파기로 이메일 행이 사라진 상태 — 회원 문의였다는 사실만 남는다.
      givenRow(memberRow(null, null, null, null, null));

      assertThat(submitter().type()).isEqualTo("member");
      assertThat(submitter().uid()).isNull();
      assertThat(submitter().emailStatus()).isNull();
    }
  }

  private InquiryItemResult.Submitter submitter() {
    InquiryDetailResult detail = service().detail(new InquiryDetailQuery(INQUIRY_ID));
    return detail.item().submitter();
  }

  private void givenRow(InquiryRow row) {
    given(inquiryRepository.findRow(INQUIRY_ID)).willReturn(Optional.of(row));
  }

  private InquiryService service() {
    return new InquiryService(
        inquiryRepository,
        categoryRepository,
        recordWriter,
        Clock.fixed(NOW, ZoneOffset.UTC),
        Period.ofYears(3));
  }

  /** 달력 단위는 존을 거쳐 뺀다 — {@code Instant}는 「몇 년 전」을 스스로 계산하지 못한다(윤년 때문이다). */
  private static Instant minus(Period period) {
    return NOW.atZone(ZoneOffset.UTC).minus(period).toInstant();
  }

  private static InquiryRow visitorRow(String email, Instant createdAt) {
    InquiryRow row = baseRow();
    given(row.getSubmitterType()).willReturn("visitor");
    given(row.getVisitorEmail()).willReturn(email);
    given(row.getCreatedAt()).willReturn(createdAt);
    return row;
  }

  private static InquiryRow memberRow(
      UUID uid, String name, String email, Boolean verified, Instant deletedAt) {
    InquiryRow row = baseRow();
    given(row.getSubmitterType()).willReturn("member");
    given(row.getSubmitterUid()).willReturn(uid);
    // 연결이 끊긴 문의는 계정 상태를 물을 것도 없다(식별자가 이미 비어 있다) — 그래서 이 스텁도 케이스에 따라 쓰이지 않는다.
    lenient().when(row.getSubmitterDeletedAt()).thenReturn(deletedAt);
    // 연결이 끊겼거나 탈퇴 대기면 서비스가 아래 값들을 읽지 않는다 — 그 사실 자체가 이 케이스의 계약이다.
    lenient().when(row.getSubmitterName()).thenReturn(name);
    lenient().when(row.getMemberEmail()).thenReturn(email);
    lenient().when(row.getMemberEmailVerified()).thenReturn(verified);
    given(row.getCreatedAt()).willReturn(NOW);
    return row;
  }

  /** 표시 판정에 관여하지 않는 칸은 비워 둔다 — 스텁이 곧 「이 케이스가 보는 값」이다. */
  private static InquiryRow baseRow() {
    InquiryRow row = mock(InquiryRow.class);
    given(row.getInquiryId()).willReturn(INQUIRY_ID);
    given(row.getCategorySlug()).willReturn("other");
    given(row.getCategoryLabelKo()).willReturn("기타");
    given(row.getStatus()).willReturn(InquiryStatus.RECEIVED);
    given(row.getContent()).willReturn("문의 내용");
    return row;
  }
}
