package com.yris.core.noticesnackbar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import com.yris.core.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.core.noticesnackbar.entity.NoticeSnackbarConfig;
import com.yris.core.noticesnackbar.repository.NoticeSnackbarConfigRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 설문 공지 스낵바를 낼지 가르기(core-web #237) — 켜짐이고 문구·주소가 둘 다 있을 때만 낸다.
 *
 * <p>DB 를 거친 실제 응답(200·204)은 통합 테스트가 본다.
 */
@ExtendWith(MockitoExtension.class)
class NoticeSnackbarServiceTest {

  private static final String MESSAGE = "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!";
  private static final String URL = "https://forms.gle/example";
  private static final Instant CONTENT_UPDATED_AT = Instant.parse("2026-11-16T12:00:00Z");

  @Mock private NoticeSnackbarConfigRepository configRepository;

  private NoticeSnackbarService service;

  @BeforeEach
  void setUp() {
    service = new NoticeSnackbarService(configRepository);
  }

  @Test
  @DisplayName("켜져 있고 문구·주소가 있으면 id·문구·주소와, updatedAt으로 content_updated_at을 낸다")
  void enabledWithContent() {
    givenConfig(true, MESSAGE, URL);

    assertThat(service.load())
        .contains(new NoticeSnackbarResult(1, MESSAGE, URL, CONTENT_UPDATED_AT));
  }

  @Test
  @DisplayName("꺼져 있으면 문구·주소가 있어도 내지 않는다")
  void disabled() {
    givenConfig(false, MESSAGE, URL);

    assertThat(service.load()).isEmpty();
  }

  @ParameterizedTest(name = "[{index}] 문구=''{0}''")
  @CsvSource(
      value = {"''", "'   '"},
      emptyValue = "")
  @DisplayName("켜져 있어도 문구가 비어 있으면(공백만 든 값 포함) 내지 않는다")
  void emptyMessage(String message) {
    givenConfig(true, message, URL);

    assertThat(service.load()).isEmpty();
  }

  @ParameterizedTest(name = "[{index}] 주소=''{0}''")
  @CsvSource(
      value = {"''", "'   '"},
      emptyValue = "")
  @DisplayName("켜져 있어도 주소가 비어 있으면(공백만 든 값 포함) 내지 않는다")
  void emptyUrl(String url) {
    givenConfig(true, MESSAGE, url);

    assertThat(service.load()).isEmpty();
  }

  @Test
  @DisplayName("설정 행이 없으면 배포가 깨진 것이라 숨기지 않고 터뜨린다")
  void missingRow() {
    given(configRepository.findById(NoticeSnackbarConfig.ID)).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.load()).isInstanceOf(IllegalStateException.class);
  }

  /**
   * 설정 행 하나. 엔티티에 setter를 두지 않는 규약(ArchUnit 룰 4)을 테스트 편의로 깨지 않으려고 값을 리플렉션으로 심는다 — 이 앱은 행을 읽기만 한다.
   */
  private void givenConfig(boolean enabled, String message, String url) {
    NoticeSnackbarConfig config = BeanUtils.instantiateClass(NoticeSnackbarConfig.class);
    ReflectionTestUtils.setField(config, "id", NoticeSnackbarConfig.ID);
    ReflectionTestUtils.setField(config, "enabled", enabled);
    ReflectionTestUtils.setField(config, "message", message);
    ReflectionTestUtils.setField(config, "url", url);
    ReflectionTestUtils.setField(config, "contentUpdatedAt", CONTENT_UPDATED_AT);
    given(configRepository.findById(NoticeSnackbarConfig.ID)).willReturn(Optional.of(config));
  }
}
