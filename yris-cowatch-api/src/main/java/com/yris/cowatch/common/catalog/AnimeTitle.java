package com.yris.cowatch.common.catalog;

/**
 * 작품명 두 언어. 둘 다 nullable이고, 없는 언어는 채우지 않고 null 그대로 둔다 — 고르기는 웹·확장이 같은 규칙으로 한다.
 *
 * @param ko 한국어 이름
 * @param en 영어 이름
 */
public record AnimeTitle(String ko, String en) {}
