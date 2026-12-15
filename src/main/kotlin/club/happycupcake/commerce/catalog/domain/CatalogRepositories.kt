package club.happycupcake.commerce.catalog.domain

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor

interface CategoryRepository : JpaRepository<Category, Long> {

    fun findAllByOrderByDisplayOrderAscIdAsc(): List<Category>
}

interface ProductRepository : JpaRepository<Product, Long>, JpaSpecificationExecutor<Product> {

    /** 목록은 카테고리를 함께 읽는다. 사진은 `default_batch_fetch_size`로 한 번에 읽는다. */
    @EntityGraph(attributePaths = ["category"])
    override fun findAll(spec: Specification<Product>, pageable: Pageable): Page<Product>

    @EntityGraph(attributePaths = ["category", "images"])
    fun findWithImagesById(id: Long): Product?
}
