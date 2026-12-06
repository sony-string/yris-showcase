package com.yris.core.inquiry.controller.external;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.inquiry.dto.api.external.request.AnimeRequestSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.FreeTextSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.GuideErrorReportSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.InquirySubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.TitledTextSubmissionRequest;
import com.yris.core.inquiry.dto.interdomain.command.SubmitInquiryCommand;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 접수 본문 읽기 — 경로가 정한 폼 종류의 변형으로 바꾸고, 그 폼에 없는 값을 거른다.
 *
 * <p>본문을 통째로 받는 DTO 를 하나 두지 않는 이유가 여기 있다: 폼마다 받을 필드가 다른데 한 DTO 로 받으면 «이 폼에 없는 필드»가 요청에 실려도 조용히
 * 무시된다. 변형으로 읽으면 알 수 없는 속성이 곧 실패다.
 *
 * <p>허니팟은 검증 어노테이션이 아니라 여기서 본다 — <b>기록</b>이 남아야 봇 트래픽의 양을 알고, 걸렸을 때의 응답이 다른 400 과 갈려야 하기 때문이다. 기록에는
 * 경로와 카테고리만 남긴다.
 */
@Slf4j
@Component
public class InquirySubmissionReader {

  /** 폼 종류 → 요청 변형. 카테고리 행의 값이 어휘 밖이면 폼 정의 단계에서 이미 걸린다. */
  private static final Map<String, Class<? extends InquirySubmissionRequest>> VARIANTS =
      Map.of(
          "anime-request", AnimeRequestSubmissionRequest.class,
          "guide-error-report", GuideErrorReportSubmissionRequest.class,
          "free-text", FreeTextSubmissionRequest.class,
          "titled-text", TitledTextSubmissionRequest.class);

  private static final String REPLY_EMAIL = "replyEmail";

  private final Validator validator;

  /**
   * 알 수 없는 속성을 거부하는 전용 mapper.
   *
   * <p>변형에 붙인 {@code @JsonIgnoreProperties(ignoreUnknown = false)} 만으로는 거부가 성립하지 않는다 — 그 값은 «무시하지
   * 말라»는 뜻일 뿐이고, 무시하지 않을 때 실패시킬지는 {@code FAIL_ON_UNKNOWN_PROPERTIES} 가 정한다. 이 기능은 기본이 꺼져 있어(실측 — 정의
   * 밖 필드를 실은 접수가 200 으로 통과했다) 여기서 켠 사본을 따로 든다.
   *
   * <p>주입받은 mapper 를 바꾸지 않고 사본을 만드는 이유: 이 엄격함이 필요한 곳은 접수 본문 하나이고, 전역으로 켜면 다른 경로가 받는 응답·요청까지 함께
   * 조여진다.
   */
  private final ObjectMapper strictMapper;

  public InquirySubmissionReader(ObjectMapper objectMapper, Validator validator) {
    this.validator = validator;
    this.strictMapper =
        objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
  }

  /** 회원 접수 — 회신처는 계정의 이메일 행이라 본문에 회신 이메일 자리가 없다. */
  public InquirySubmissionRequest readMember(JsonNode body, String formType, String categorySlug) {
    if (body != null && body.has(REPLY_EMAIL)) {
      throw new InvalidRequestException("이 폼에 없는 필드입니다: " + REPLY_EMAIL);
    }
    return read(body, formType, categorySlug, "/v1/inquiries");
  }

  /** 비회원 접수 — 회신 이메일의 필수 여부는 카테고리가 정한다. */
  public InquirySubmissionRequest readVisitor(
      JsonNode body, String formType, String categorySlug, boolean replyEmailRequired) {
    InquirySubmissionRequest request = read(body, formType, categorySlug, "/v1/visitors/inquiries");
    if (replyEmailRequired && request.replyEmail() == null) {
      throw new InvalidRequestException("회신 이메일이 필요합니다.");
    }
    return request;
  }

  /** 변형 → 도메인 계약. 폼마다 채워지는 칸이 다르다는 사실이 여기서 한 형태로 접힌다. */
  public SubmitInquiryCommand.Content toContent(InquirySubmissionRequest request) {
    return switch (request) {
      case AnimeRequestSubmissionRequest animeRequest ->
          new SubmitInquiryCommand.Content(
              null, animeRequest.content(), animeRequest.requestedAnimeTitle(), null);
      case FreeTextSubmissionRequest freeText ->
          new SubmitInquiryCommand.Content(null, freeText.content(), null, null);
      case TitledTextSubmissionRequest titledText ->
          new SubmitInquiryCommand.Content(titledText.title(), titledText.content(), null, null);
      case GuideErrorReportSubmissionRequest report ->
          new SubmitInquiryCommand.Content(
              null,
              report.content(),
              null,
              new SubmitInquiryCommand.Report(
                  report.animeId(),
                  report.seasonNumber(),
                  report.episodeNumber(),
                  report.reportType(),
                  report.blockType(),
                  report.lang()));
    };
  }

  private InquirySubmissionRequest read(
      JsonNode body, String formType, String categorySlug, String path) {
    Class<? extends InquirySubmissionRequest> variant = VARIANTS.get(formType);
    if (variant == null) {
      throw new IllegalStateException("요청 변형이 없는 폼 종류입니다: " + formType);
    }

    InquirySubmissionRequest request;
    try {
      request = strictMapper.treeToValue(body, variant);
    } catch (JacksonException e) {
      // 알 수 없는 속성·타입 불일치가 여기로 온다 — 어느 쪽이든 폼 정의와 다른 본문이다.
      throw new InvalidRequestException("요청 본문이 폼 정의와 맞지 않습니다.");
    }

    // 칸이 아예 없는 것은 함정에 걸린 것이 아니라 폼 정의와 다른 본문이다 — 우리 화면은 늘 빈
    // 문자열을 싣는다.
    if (request.extra() == null) {
      throw new InvalidRequestException("요청 본문이 폼 정의와 맞지 않습니다.");
    }
    // 형식 검증보다 먼저 본다. 뒤에 두면 함정에 걸린 요청이라도 다른 칸이 형식에 어긋나는 순간
    // 400 이 나가고, 그 차이가 곧 「이 칸만 비우면 된다」는 단서가 된다.
    if (!request.extra().isEmpty()) {
      throw new HoneypotTrippedException(categorySlug, path);
    }
    validate(request);
    return request;
  }

  /**
   * 형식 검증 — 컨트롤러 인자가 아니라 변형을 직접 읽으므로 {@code @Valid} 가 걸리지 않아 손으로 돌린다.
   *
   * <p><b>위반 내용을 응답에 싣지 않는다</b> — 이 경로의 응답은 어느 경우든 서로 같아야 하기 때문이다. 접수된 요청도, 함정에 걸린 요청도, 한도에 걸린 요청도
   * 본문 없는 같은 200 을 받는데, 실패 쪽만 어느 칸이 왜 틀렸는지 말해 주면 그 상세함이 곧 «이 요청은 다른 길로 갔다»는 신호가 된다.
   *
   * <p>사람이 잃는 것은 없다. 어느 칸이 왜 틀렸는지는 화면이 폼 정의로 먼저 판정해 그 칸 아래에 문구로 띄우고, 거기서 막힌 요청은 서버까지 오지 않는다 — 이 400
   * 에 닿는 것은 그 검사기를 지나지 않은 요청뿐이다.
   */
  private void validate(InquirySubmissionRequest request) {
    Set<ConstraintViolation<InquirySubmissionRequest>> violations = validator.validate(request);
    if (!violations.isEmpty()) {
      throw new InvalidRequestException("요청 본문이 폼 정의와 맞지 않습니다.");
    }
  }
}
