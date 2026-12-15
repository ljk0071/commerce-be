package club.happycupcake.commerce.catalog.domain

import java.util.Locale
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.query.EscapeCharacter

/** 상품 목록 필터(BACKEND_GUIDE "페이지"). */
object ProductSpecifications {

    /** [slug]인 카테고리의 상품. 없는 slug면 결과가 비어 있다. */
    fun inCategory(slug: String): Specification<Product> =
        Specification { root, _, cb -> cb.equal(root.get<Category>("category").get<String>("slug"), slug) }

    /** 상품명 부분 일치. 대소문자를 구분하지 않고, `%`, `_`, `\`는 글자 그대로 찾는다. */
    fun nameContains(keyword: String): Specification<Product> {
        val pattern = "%" + EscapeCharacter.DEFAULT.escape(keyword.lowercase(Locale.ROOT)) + "%"
        return Specification { root, _, cb -> cb.like(cb.lower(root.get("name")), pattern, EscapeCharacter.DEFAULT.escapeCharacter) }
    }
}
