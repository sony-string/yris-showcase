package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.command.SaveAnimeTitlesCommand;
import com.yris.admin.anime.dto.interdomain.result.AnimePresentationResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeRecordWriter.StoredPresentation;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectAnimeTitleCommand;
import com.yris.admin.animemeta.service.AnimeMetaService;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.common.title.TitleDivergence;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 작품 관리 편집 화면의 표시 정보와 작품 제목 저장.
 *
 * <p><strong>정본은 어드민이 적용·확인한 값이다</strong>(스토리 결정 SD-17). 한국어는 「작품·회차 메타」 탭의 교정 경로를 그대로 불러 파이프라인 작품
 * 메타(수기 표시)와 운영 DB 양쪽에 같은 값을 쓰고, 영어는 운영 DB에만 쓴다 — 파이프라인 계약에 작품 영어 제목의 수기 칸이 없다.
 *
 * <p><strong>트랜잭션 경계를 걸지 않는다.</strong> 두 논리 DB를 읽고 쓰므로 각 쓰기·읽기가 자기 매니저로 자기 경계를 연다({@code
 * cross-database.md} §4-1). 쓰기 순서는 한국어 → 영어이고 앞이 실패하면 뒤를 부르지 않는다. 뒤가 실패해도 앞을 되돌리지 않는다 — 같은 값으로 다시
 * 저장하는 것이 복구이고, 교정 계약은 같은 값 재기록이 안전하다.
 */
@Service
public class AnimePresentationService {

  /** 제목 길이 상한 — 위임한 한국어 교정 경로의 상한과 같다. 두 언어를 쓰기 전에 함께 검사한다. */
  private static final int TITLE_MAX_LENGTH = 500;

  private final AnimeRecordWriter animeRecordWriter;
  private final AnimeMetaViewRepository animeMetaViewRepository;
  private final AnimeMetaService animeMetaService;
  private final AssetUrlAssembler assetUrlAssembler;
  private final GuidePageCache guidePageCache;

  public AnimePresentationService(
      AnimeRecordWriter animeRecordWriter,
      AnimeMetaViewRepository animeMetaViewRepository,
      AnimeMetaService animeMetaService,
      AssetUrlAssembler assetUrlAssembler,
      GuidePageCache guidePageCache) {
    this.animeRecordWriter = animeRecordWriter;
    this.animeMetaViewRepository = animeMetaViewRepository;
    this.animeMetaService = animeMetaService;
    this.assetUrlAssembler = assetUrlAssembler;
    this.guidePageCache = guidePageCache;
  }

  /**
   * 편집 화면 표시 정보 — 운영 DB 제목·커버와 파이프라인 대표 행의 영어 제목, 그리고 갈림.
   *
   * <p>파이프라인 대표 행이 없는 것은 정상이다(잡 전 작품) — 수집값이 {@code null}이고 갈림이 아니다.
   *
   * @throws AnimeException 운영 DB에 그 작품 행이 없으면 {@code anime-not-found}
   */
  public AnimePresentationResult presentation(long animeId) {
    StoredPresentation stored =
        animeRecordWriter
            .readPresentation(animeId)
            .orElseThrow(() -> AnimeException.animeNotFound(animeId));
    String collectedTitleEn =
        animeMetaViewRepository
            .findByAnimeIdAndEpisodeOrdinalIsNull(animeId)
            .map(AnimeMetaView::getTitleEnglish)
            .orElse(null);
    return new AnimePresentationResult(
        animeId,
        stored.titleKo(),
        stored.titleEn(),
        collectedTitleEn,
        TitleDivergence.diverged(collectedTitleEn, stored.titleEn()),
        assetUrlAssembler.absoluteOrNull(stored.coverAssetKey()));
  }

  /**
   * 작품 제목 저장 — 작품 존재 확인 → 두 언어 선검증 → 한국어 → 영어.
   *
   * <p>작품 존재를 <strong>먼저</strong> 본다. 한국어 교정 계약은 작품 메타 행이 없으면 만들어 쓰므로, 확인 없이 부르면 없는 작품의 메타 행이
   * 파이프라인에 생긴다.
   *
   * @return 저장 뒤의 표시 정보
   * @throws AnimeException 작품이 없으면 {@code anime-not-found}, 둘 다 비면 {@code missing-required-field},
   *     길이 초과면 {@code invalid-request}({@code detail}은 항목 이름), 한국어 성공 뒤 영어 쓰기 장애면 {@code
   *     upstream-unavailable}({@code detail}은 {@code titleEn})
   * @throws com.yris.admin.animemeta.exception.AnimeMetaException 한국어 교정 경로가 낸 실패({@code
   *     contract-rejected}·{@code upstream-unavailable}) — 그대로 올린다
   */
  public AnimePresentationResult saveTitles(SaveAnimeTitlesCommand command) {
    long animeId = command.animeId();
    if (!animeRecordWriter.exists(animeId)) {
      throw AnimeException.animeNotFound(animeId);
    }
    String titleKo = trimToNull(command.titleKo());
    String titleEn = trimToNull(command.titleEn());
    requireTitles(titleKo, titleEn);

    // 제목은 가이드 페이지 첫 HTML의 제목·본문에 실린다. 한국어만 쓰고 영어에서 실패해도 바뀐 것이 있으므로 그때도 캐시를 지운다.
    boolean written = false;
    try {
      if (titleKo != null) {
        animeMetaService.correctAnimeTitle(
            new CorrectAnimeTitleCommand(animeId, titleKo, command.actorName()));
        written = true;
      }
      if (titleEn != null) {
        try {
          animeRecordWriter.writeTitleEn(animeId, titleEn);
        } catch (RuntimeException exception) {
          throw AnimeException.titleWriteUnavailable("titleEn");
        }
        written = true;
      }
    } finally {
      if (written) {
        guidePageCache.invalidate(animeId);
      }
    }
    return presentation(animeId);
  }

  /** 두 언어를 쓰기 전에 함께 검사한다 — 영어가 너무 길어 실패할 요청이 한국어만 써 놓고 끝나지 않게. */
  private static void requireTitles(String titleKo, String titleEn) {
    if (titleKo == null && titleEn == null) {
      throw AnimeException.missingRequiredField("titleKo,titleEn");
    }
    List<String> tooLong = new ArrayList<>();
    if (titleKo != null && titleKo.length() > TITLE_MAX_LENGTH) {
      tooLong.add("titleKo");
    }
    if (titleEn != null && titleEn.length() > TITLE_MAX_LENGTH) {
      tooLong.add("titleEn");
    }
    if (!tooLong.isEmpty()) {
      throw AnimeException.invalidRequest(String.join(",", tooLong));
    }
  }

  private static String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
