package club.happycupcake.commerce.common

/**
 * 앞에서 [max]개 UTF-16 문자까지 자른다. 계약의 길이(@Size, JS length)가 UTF-16 단위라 그에 맞춘다.
 * 이모지처럼 두 칸인 문자(서로게이트 쌍)가 경계에 걸리면 반쪽을 남기지 않고 통째로 뺀다.
 */
fun String.truncate(max: Int): String = if (length <= max || !this[max - 1].isHighSurrogate()) take(max) else take(max - 1)
