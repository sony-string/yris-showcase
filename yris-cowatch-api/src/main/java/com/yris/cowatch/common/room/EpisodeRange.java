package com.yris.cowatch.common.room;

/**
 * 방의 회차 범위. 시작과 끝이 같을 수 있고 시즌을 걸칠 수 있다.
 *
 * @param start 시작 회차
 * @param end 끝 회차
 */
public record EpisodeRange(EpisodeRef start, EpisodeRef end) {}
