package com.yris.core.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.inquiry.dto.api.external.request.AnimeRequestSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.FreeTextSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.GuideErrorReportSubmissionRequest;
import com.yris.core.inquiry.dto.api.external.request.TitledTextSubmissionRequest;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 폼 정의와 요청 변형이 같은 필드를 말하는가.
 *
 * <p>둘은 서로를 모른다: 정의는 화면이 무엇을 그릴지, 변형은 서버가 무엇을 받을지를 각자 선언한다. 어긋나면 증상이 조용하다 — 정의에만 있는 필드는 화면이 그려도 보내면
 * 400 이 되고, 변형에만 있는 필드는 화면이 영영 채우지 않는다.
 *
 * <p>비회원 정의로 대조하는 이유: 회신 이메일까지 포함한 쪽이 변형의 전 필드와 같은 집합이다.
 */
class FormDefinitionCoverageTest {

  private static final Map<FormType, Class<? extends Record>> VARIANTS =
      Map.of(
          FormType.ANIME_REQUEST, AnimeRequestSubmissionRequest.class,
          FormType.GUIDE_ERROR_REPORT, GuideErrorReportSubmissionRequest.class,
          FormType.FREE_TEXT, FreeTextSubmissionRequest.class,
          FormType.TITLED_TEXT, TitledTextSubmissionRequest.class);

  @Test
  @DisplayName("요청 변형의 필드와 비회원 폼 정의의 필드가 정확히 같다")
  void everyVariantFieldIsDefined() {
    assertThat(VARIANTS).hasSize(FormType.values().length);

    VARIANTS.forEach(
        (formType, variant) ->
            assertThat(componentsOf(variant))
                .as("%s 변형과 폼 정의의 필드 집합", formType.code())
                .containsExactlyInAnyOrderElementsOf(wireFieldsOf(formType)));
  }

  @Test
  @DisplayName("회원 폼에는 회신 이메일 필드가 없다")
  void memberFormCarriesNoReplyEmail() {
    for (FormType formType : FormType.values()) {
      assertThat(formType.memberFields())
          .as("%s 회원 폼", formType.code())
          .extracting(FormFieldSpec::name)
          .doesNotContain("replyEmail");
    }
  }

  private static List<String> componentsOf(Class<? extends Record> variant) {
    return Arrays.stream(variant.getRecordComponents()).map(RecordComponent::getName).toList();
  }

  private static List<String> wireFieldsOf(FormType formType) {
    return formType.visitorFields(true).stream()
        .flatMap(field -> field.wireFields().stream())
        .toList();
  }
}
