package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.UploadCoverCommand;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeCoverService;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.common.exception.CoverImageException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.image.ContentAddressedKey;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 커버 업로드가 <strong>키를 남기는가</strong>, 그리고 실패했을 때 <strong>무엇을 건드리지 않는가</strong>.
 *
 * <p>이미지 저장소 빈을 가짜로 갈아 끼운다(SPEC §6 — 배선 담당이 정해지기 전의 개발 방식이 그것이다). 다만 가짜도 <strong>진짜 키 규칙</strong>을
 * 쓴다: 재업로드 동작 전체가 «같은 바이트면 같은 키»에 얹혀 있어, 그 규칙을 가짜가 흉내 내면 테스트가 검증하는 것이 사라진다.
 */
@PostgresSpringBootTest
class AnimeCoverIT {

  private static final byte[] PNG = pngBytes((byte) 1);
  private static final byte[] OTHER_PNG = pngBytes((byte) 2);

  @Autowired private AnimeCoverService animeCoverService;
  @Autowired private AnimeService animeService;

  @MockitoBean private ImageStore imageStore;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void storeReturnsRealKeys() {
    willAnswer(
            invocation ->
                ContentAddressedKey.of(invocation.getArgument(0), invocation.getArgument(1)))
        .given(imageStore)
        .put(anyString(), any(), anyString());
  }

  @AfterEach
  void clearBothDatabases() {
    JdbcClient.create(guideGenDataSource).sql("DELETE FROM onboarding_config").update();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Test
  @DisplayName("업로드하면 cover_asset_key에 키가 적히고 응답은 완성 URL이다")
  void storesKeyAndReturnsAbsoluteUrl() {
    long animeId = registerAnime();

    String url = animeCoverService.upload(new UploadCoverCommand(animeId, PNG)).coverAssetUrl();

    String storedKey = coverAssetKeyOf(animeId);
    assertThat(storedKey)
        .as("저장하는 값은 키다 — CDN 도메인이 바뀌어도 행을 손대지 않는다")
        .matches("cover/%d/cover\\.[0-9a-f]{16}\\.img".formatted(animeId));
    assertThat(url).as("응답은 완성 URL이다 — 화면이 바로 그린다").endsWith(storedKey);
  }

  /** 키가 콘텐츠 주소라 같은 바이트면 같은 자리를 덮는다 — 객체가 쌓이지 않는 유일한 경우다. */
  @Test
  @DisplayName("같은 파일을 다시 올리면 키가 그대로다")
  void reuploadingSameBytesKeepsTheSameKey() {
    long animeId = registerAnime();

    String first = animeCoverService.upload(new UploadCoverCommand(animeId, PNG)).coverAssetUrl();
    String second = animeCoverService.upload(new UploadCoverCommand(animeId, PNG)).coverAssetUrl();

    assertThat(second).isEqualTo(first);
  }

  /** 바이트가 다르면 키가 달라지고 옛 객체는 고아로 남는다 — 지우지 않는 것이 받아들인 대가다(SPEC §8). */
  @Test
  @DisplayName("다른 파일을 올리면 키가 바뀌고 cover_asset_key가 갱신된다")
  void reuploadingDifferentBytesRotatesTheKey() {
    long animeId = registerAnime();
    animeCoverService.upload(new UploadCoverCommand(animeId, PNG));
    String firstKey = coverAssetKeyOf(animeId);

    animeCoverService.upload(new UploadCoverCommand(animeId, OTHER_PNG));

    assertThat(coverAssetKeyOf(animeId)).isNotEqualTo(firstKey);
  }

  /**
   * 저장소 장애가 <strong>아무것도 되돌리지 않는다</strong>.
   *
   * <p>키를 갱신하지 않으므로 이전 커버가 그대로 살아 있고, 등록 설정은 다른 엔드포인트라 애초에 이 실패에 걸리지 않는다(PRD NFR-2).
   */
  @Test
  @DisplayName("저장소가 죽으면 502이고 이전 커버와 등록 설정이 그대로다")
  void keepsPreviousCoverAndRegistrationWhenStoreFails() {
    long animeId = registerAnime();
    animeCoverService.upload(new UploadCoverCommand(animeId, PNG));
    String survivingKey = coverAssetKeyOf(animeId);

    willThrow(new ImageStoreException("s3 down", null))
        .given(imageStore)
        .put(anyString(), any(), anyString());

    assertThatThrownBy(() -> animeCoverService.upload(new UploadCoverCommand(animeId, OTHER_PNG)))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COVER_UPLOAD_FAILED));

    assertThat(coverAssetKeyOf(animeId)).isEqualTo(survivingKey);
    assertThat(registrationCount(animeId)).as("등록 설정은 커버 실패와 무관하다").isEqualTo(1);
  }

  @Test
  @DisplayName("없는 작품이면 404이고 저장소를 부르지 않는다")
  void rejectsMissingAnimeBeforeUploading() {
    assertThatThrownBy(() -> animeCoverService.upload(new UploadCoverCommand(999_999L, PNG)))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.ANIME_NOT_FOUND));

    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  /** 못 쓰는 파일로 저장소를 부르지 않는다 — 검증이 업로드 앞에 있어야 하는 이유가 이것이다. */
  @Test
  @DisplayName("형식이 어긋나면 저장소를 부르기 전에 걸린다")
  void rejectsInvalidFileBeforeUploading() {
    long animeId = registerAnime();

    // 검사기가 공용 자리로 옮겨 가며 실패도 공용 예외가 됐다(FDH-230 SD-25) — 슬러그는 그대로다.
    assertThatThrownBy(
            () -> animeCoverService.upload(new UploadCoverCommand(animeId, "%PDF-1.7".getBytes())))
        .isInstanceOfSatisfying(
            CoverImageException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_COVER_FILE));

    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  private long registerAnime() {
    return animeService
        .register(
            new AnimeRegistrationCommand(
                "onepiece.fandom.com",
                List.of(new AnilistMediaId(1, 21)),
                37_854L,
                List.of("episode-summary"),
                "wiki_catalog",
                new SourceToggles(true, false),
                null,
                null,
                "kyp"))
        .animeId();
  }

  private String coverAssetKeyOf(long animeId) {
    return JdbcClient.create(coreDataSource)
        .sql("SELECT cover_asset_key FROM anime WHERE id = :id")
        .param("id", animeId)
        .query(String.class)
        .single();
  }

  private long registrationCount(long animeId) {
    return JdbcClient.create(guideGenDataSource)
        .sql("SELECT count(*) FROM contract.v_onboarding_registration WHERE anime_id = :id")
        .param("id", animeId)
        .query(Long.class)
        .single();
  }

  /** 매직 바이트만 진짜인 최소 PNG. 검증이 보는 것이 앞부분이라 그 뒤는 어떤 값이어도 된다. */
  private static byte[] pngBytes(byte filler) {
    byte[] bytes = new byte[64];
    System.arraycopy(
        new byte[] {(byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A},
        0,
        bytes,
        0,
        8);
    java.util.Arrays.fill(bytes, 8, bytes.length, filler);
    return bytes;
  }
}
