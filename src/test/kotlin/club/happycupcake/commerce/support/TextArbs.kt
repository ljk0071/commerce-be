package club.happycupcake.commerce.support

import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.az
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string

/** 한글, 영문 소문자, 공백, 이모지(UTF-16 두 칸인 서로게이트 쌍)를 섞은 문자. 길이 제한과 자르기를 시험할 때 쓴다. */
private val textCodepoints: Arb<Codepoint> =
    Arb.choice(
        Arb.int(0xAC00..0xD7A3).map(::Codepoint),
        Codepoint.az(),
        Arb.element(Codepoint(' '.code)),
        Arb.int(0x1F300..0x1FAFF).map(::Codepoint),
    )

/** 코드포인트 [size]개로 만든 문자열. */
fun Arb.Companion.text(size: IntRange): Arb<String> = Arb.string(size, textCodepoints)

/** 서로게이트 쌍이 반으로 잘리지 않았다. 잘린 문자는 UTF-8로 바꿀 수 없어 `?`가 된다. */
fun String.isWellFormed(): Boolean = String(toByteArray(Charsets.UTF_8), Charsets.UTF_8) == this
